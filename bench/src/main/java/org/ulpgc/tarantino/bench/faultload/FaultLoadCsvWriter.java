package org.ulpgc.tarantino.bench.faultload;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/**
 * Thread-safe {@link FaultLoadSampleSink} implementing the two-phase live-CSV and compressed-GZIP output contract for
 * {@code bench fault-load} (SPEC §8.4, §9 and PR #46 commit {@code 96a6d74} / PR #53).
 *
 * <p>Writes {@code sequence} as the first column, preserving each sample's planned open-loop {@code sequenceNumber}
 * while flushing rows in completion order to {@code load/fault-load.csv} so live consumers such as
 * {@code bench fault recovered} ({@code QuietLoad}) can compute the longest gap-free prefix starting from 1. On clean
 * {@link #close()}, verifies that the written sequence numbers form a gap-free range {@code 1..N}, compresses
 * atomically into {@code load/fault-load.csv.gz}, and deletes {@code load/fault-load.csv}. On {@link #abort()}, write
 * failure, or sequence gap, leaves {@code load/fault-load.csv} intact and does not write
 * {@code load/fault-load.csv.gz}.</p>
 */
public final class FaultLoadCsvWriter implements FaultLoadSampleSink {

    public static final String LOAD_DIRECTORY = "load";
    public static final String LIVE_FILE_NAME = "fault-load.csv";
    public static final String COMPRESSED_FILE_NAME = "fault-load.csv.gz";
    public static final String HEADER =
            "sequence,scheduled_at,started_at,completed_at,path,kind,status,latency_us,request_id,worker,node,index_version,error_kind,probe";

    private static final int COPY_BUFFER_BYTES = 8192;

    private final Path liveCsvPath;
    private final Path compressedCsvGzPath;
    private final BufferedWriter writer;
    private final Set<Long> outOfOrderSequences = new HashSet<>();

    private long nextContiguousSequence = 1L;
    private long writtenSampleCount;
    private boolean aborted;
    private boolean writeFailed;
    private boolean closed;

    private FaultLoadCsvWriter(Path liveCsvPath, Path compressedCsvGzPath, BufferedWriter writer) {
        this.liveCsvPath = liveCsvPath;
        this.compressedCsvGzPath = compressedCsvGzPath;
        this.writer = writer;
    }

    /** Opens {@code <runDirectory>/load/fault-load.csv} targeting {@code <runDirectory>/load/fault-load.csv.gz}. */
    public static FaultLoadCsvWriter openInRunDirectory(Path runDirectory) throws IOException {
        Objects.requireNonNull(runDirectory, "runDirectory must not be null");
        Path loadDir = runDirectory.resolve(LOAD_DIRECTORY);
        return open(loadDir.resolve(LIVE_FILE_NAME), loadDir.resolve(COMPRESSED_FILE_NAME));
    }

    /** Opens a live CSV writer at {@code liveCsvPath} that atomically compresses into {@code compressedCsvGzPath}. */
    public static FaultLoadCsvWriter open(Path liveCsvPath, Path compressedCsvGzPath) throws IOException {
        Objects.requireNonNull(liveCsvPath, "liveCsvPath must not be null");
        Objects.requireNonNull(compressedCsvGzPath, "compressedCsvGzPath must not be null");
        if (liveCsvPath.toAbsolutePath().normalize().equals(compressedCsvGzPath.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException("liveCsvPath and compressedCsvGzPath must be distinct paths");
        }
        Path parent = liveCsvPath.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        BufferedWriter bufferedWriter = Files.newBufferedWriter(
                liveCsvPath,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        try {
            bufferedWriter.write(HEADER);
            bufferedWriter.write('\n');
            bufferedWriter.flush();
        } catch (IOException failure) {
            try {
                bufferedWriter.close();
            } catch (IOException suppressed) {
                failure.addSuppressed(suppressed);
            }
            throw failure;
        }
        return new FaultLoadCsvWriter(liveCsvPath, compressedCsvGzPath, bufferedWriter);
    }

    /** Writes one sample row in completion order, tracks sequence continuity, and flushes immediately. */
    @Override
    public synchronized void onSample(FaultLoadSample sample) {
        Objects.requireNonNull(sample, "sample must not be null");
        if (closed) {
            throw new IllegalStateException("FaultLoadCsvWriter is already closed");
        }
        long sequence = sample.sequenceNumber();
        if (sequence < nextContiguousSequence || outOfOrderSequences.contains(sequence)) {
            writeFailed = true;
            throw new IllegalArgumentException("Duplicate sequence number: " + sequence);
        }
        try {
            writer.write(formatRow(sample));
            writer.write('\n');
            writer.flush();
            recordSequence(sequence);
            writtenSampleCount++;
        } catch (IOException failure) {
            writeFailed = true;
            throw new UncheckedIOException("Failed to write sample to " + liveCsvPath, failure);
        }
    }

    /**
     * Aborts clean finalization: closes the live CSV writer while preserving {@code fault-load.csv} on disk and
     * preventing {@code fault-load.csv.gz} from being written.
     */
    @Override
    public synchronized void abort() {
        aborted = true;
        if (closed) {
            return;
        }
        closed = true;
        closeWriterQuietly();
    }

    /**
     * Closes the writer cleanly: verifies gap-free {@code sequence} coverage from 1, compresses
     * {@code fault-load.csv} atomically into {@code fault-load.csv.gz}, and deletes {@code fault-load.csv}, unless
     * {@link #abort()} was called or a prior write failed.
     */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            writer.flush();
        } catch (IOException failure) {
            writeFailed = true;
            closeWriterSuppressing(failure);
            throw new UncheckedIOException("Failed to flush " + liveCsvPath, failure);
        }
        try {
            writer.close();
        } catch (IOException failure) {
            writeFailed = true;
            throw new UncheckedIOException("Failed to close " + liveCsvPath, failure);
        }
        if (aborted || writeFailed) {
            return;
        }
        if (!outOfOrderSequences.isEmpty()) {
            writeFailed = true;
            throw new IllegalStateException(
                    "Cannot finalize " + compressedCsvGzPath + " with a sequence gap: contiguous prefix ends at "
                            + (nextContiguousSequence - 1L) + ", written rows=" + writtenSampleCount);
        }
        try {
            compressAndReplaceAtomically();
            Files.deleteIfExists(liveCsvPath);
        } catch (IOException failure) {
            throw new UncheckedIOException(
                    "Failed to finalize compressed fault-load CSV " + compressedCsvGzPath, failure);
        }
    }

    /** Returns the uncompressed live CSV path written while running. */
    public Path liveFile() {
        return liveCsvPath;
    }

    /** Returns the final gzip-compressed CSV path written on clean close. */
    public Path compressedFile() {
        return compressedCsvGzPath;
    }

    /** Returns the number of sample rows successfully written and flushed. */
    public synchronized long writtenSampleCount() {
        return writtenSampleCount;
    }

    /**
     * Returns the highest sequence number such that every planned request {@code 1..contiguousSequenceEnd()} has been
     * written without a gap, or {@code 0} when sequence 1 has not been written yet.
     */
    public synchronized long contiguousSequenceEnd() {
        return nextContiguousSequence - 1L;
    }

    /** {@code true} once {@link #close()} or {@link #abort()} has completed. */
    public synchronized boolean isClosed() {
        return closed;
    }

    /** {@code true} when {@link #abort()} was invoked. */
    public synchronized boolean isAborted() {
        return aborted;
    }

    static String formatRow(FaultLoadSample sample) {
        StringBuilder row = new StringBuilder(176);
        appendField(row, Long.toString(sample.sequenceNumber()), false);
        appendField(row, sample.scheduledAt().toString(), true);
        appendField(row, sample.startedAt().map(Instant::toString).orElse(""), true);
        appendField(row, sample.completedAt().toString(), true);
        appendField(row, sample.path(), true);
        appendField(row, mapKind(sample.requestKind()), true);
        appendField(row, sample.status().isPresent() ? Integer.toString(sample.status().getAsInt()) : "", true);
        appendField(
                row,
                sample.latencyMicros().isPresent() ? Long.toString(sample.latencyMicros().getAsLong()) : "",
                true);
        appendField(row, sample.requestId().orElse(""), true);
        appendField(row, sample.worker().orElse(""), true);
        appendField(row, sample.node().orElse(""), true);
        appendField(row, sample.indexVersion().orElse(""), true);
        appendField(row, mapErrorKind(sample.outcome()), true);
        appendField(row, mapProbeStatus(sample.probeValidation().status()), true);
        return row.toString();
    }

    static String mapKind(WorkloadSelector.RequestKind kind) {
        return switch (kind) {
            case NORMAL -> "query";
            case PROBE -> "probe";
        };
    }

    static String mapErrorKind(FaultLoadSample.Outcome outcome) {
        return switch (outcome) {
            case COMPLETED -> "";
            case HTTP_ERROR -> "http_error";
            case TIMEOUT -> "timeout";
            case CONNECTION_ERROR -> "connection_error";
            case SATURATED -> "saturated";
            case CANCELLED -> "cancelled";
        };
    }

    static String mapProbeStatus(ProbeValidationResult.Status status) {
        return switch (status) {
            case NOT_APPLICABLE -> "";
            case VALID -> "ok";
            case INCORRECT_TOTAL -> "incorrect_total";
            case INCORRECT_BOOK_IDS -> "incorrect_book_ids";
            case INCORRECT_TOTAL_AND_BOOK_IDS -> "incorrect_total_and_book_ids";
            case INVALID_BODY -> "invalid_body";
        };
    }

    private void recordSequence(long sequence) {
        if (sequence == nextContiguousSequence) {
            nextContiguousSequence++;
            while (outOfOrderSequences.remove(nextContiguousSequence)) {
                nextContiguousSequence++;
            }
        } else {
            outOfOrderSequences.add(sequence);
        }
    }

    private void compressAndReplaceAtomically() throws IOException {
        Path targetParent = compressedCsvGzPath.toAbsolutePath().getParent();
        if (targetParent != null) {
            Files.createDirectories(targetParent);
        }
        Path tempFile = Files.createTempFile(targetParent, compressedCsvGzPath.getFileName().toString(), ".tmp");
        try {
            try (InputStream input = Files.newInputStream(liveCsvPath);
                    OutputStream fileOut = Files.newOutputStream(
                            tempFile,
                            StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING,
                            StandardOpenOption.WRITE);
                    GZIPOutputStream gzipOut = new GZIPOutputStream(fileOut)) {
                byte[] buffer = new byte[COPY_BUFFER_BYTES];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    gzipOut.write(buffer, 0, read);
                }
                gzipOut.finish();
            }
            moveReplacing(tempFile, compressedCsvGzPath);
        } catch (IOException failure) {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void closeWriterQuietly() {
        IOException flushFailure = null;
        try {
            writer.flush();
        } catch (IOException failure) {
            flushFailure = failure;
        }
        try {
            writer.close();
        } catch (IOException closeFailure) {
            if (flushFailure != null) {
                flushFailure.addSuppressed(closeFailure);
            } else {
                flushFailure = closeFailure;
            }
        }
        if (flushFailure != null) {
            throw new UncheckedIOException("Failed to close aborted live CSV " + liveCsvPath, flushFailure);
        }
    }

    private void closeWriterSuppressing(IOException primary) {
        try {
            writer.close();
        } catch (IOException suppressed) {
            primary.addSuppressed(suppressed);
        }
    }

    private static void appendField(StringBuilder builder, String value, boolean prependComma) {
        if (prependComma) {
            builder.append(',');
        }
        builder.append(escapeCsv(value));
    }

    private static String escapeCsv(String value) {
        boolean needsQuoting = false;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == ',' || ch == '"' || ch == '\n' || ch == '\r') {
                needsQuoting = true;
                break;
            }
        }
        if (!needsQuoting) {
            return value;
        }
        StringBuilder quoted = new StringBuilder(value.length() + 4);
        quoted.append('"');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == '"') {
                quoted.append("\"\"");
            } else {
                quoted.append(ch);
            }
        }
        quoted.append('"');
        return quoted.toString();
    }
}
