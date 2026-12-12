package org.ulpgc.tarantino.bench.trace;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/**
 * Streaming RFC 4180 CSV reader for the load files of a run, {@code bench load}'s {@code load/<trial>-<phase>.csv}
 * and {@code bench fault-load}'s {@code load/fault-load.csv}, plain or {@code .csv.gz}, converting rows directly into {@link LoadObservation} instances (SPEC §9).
 *
 * <p>Resolves fields strictly by header column name so reordered or extra columns (such as {@code index_version} or
 * {@code computed_by}) are handled without positional coupling. Mandatory columns ({@code instant}, {@code path},
 * {@code status}, {@code latency_us}, {@code error_kind}) and field values are validated with row and column context.
 * Streams one record at a time and always closes underlying streams and readers.</p>
 */
public final class LoadCsvReader {

    public static final String COLUMN_INSTANT = "instant";
    public static final String COLUMN_SCHEDULED_AT = "scheduled_at";
    public static final String COLUMN_STARTED_AT = "started_at";
    public static final String COLUMN_PATH = "path";
    public static final String COLUMN_STATUS = "status";
    public static final String COLUMN_LATENCY_US = "latency_us";
    public static final String COLUMN_REQUEST_ID = "request_id";
    public static final String COLUMN_WORKER = "worker";
    public static final String COLUMN_NODE = "node";
    public static final String COLUMN_ERROR_KIND = "error_kind";

    private static final String GZIP_SUFFIX = ".gz";
    private static final char UTF8_BOM = '\uFEFF';
    private static final int MIN_HTTP_STATUS = 100;
    private static final int MAX_HTTP_STATUS = 599;

    private static final List<String> COMMON_MANDATORY_COLUMNS = List.of(
            COLUMN_PATH,
            COLUMN_STATUS,
            COLUMN_LATENCY_US,
            COLUMN_ERROR_KIND);

    /** Streams a plain {@code .csv} or compressed {@code .csv.gz} file into {@code consumer}, returning row count. */
    public long readFile(Path file, Consumer<LoadObservation> consumer) throws IOException {
        Objects.requireNonNull(file, "file must not be null");
        Objects.requireNonNull(consumer, "consumer must not be null");
        Path fileName = file.getFileName();
        boolean gzip = fileName != null
                && fileName.toString().toLowerCase(Locale.ROOT).endsWith(GZIP_SUFFIX);
        return read(Files.newInputStream(file), gzip, consumer);
    }

    /** Convenience method that streams {@code file} and returns an immutable list of {@link LoadObservation}. */
    public List<LoadObservation> readFile(Path file) throws IOException {
        List<LoadObservation> observations = new ArrayList<>();
        readFile(file, observations::add);
        return List.copyOf(observations);
    }

    /**
     * Streams a plain or GZIP-compressed {@link InputStream} into {@code consumer}, returning the number of parsed
     * observations. Always closes {@code input} even if GZIP initialization or CSV parsing fails.
     */
    public long read(InputStream input, boolean gzip, Consumer<LoadObservation> consumer) throws IOException {
        Objects.requireNonNull(input, "input must not be null");
        Objects.requireNonNull(consumer, "consumer must not be null");
        try (InputStream raw = input;
             InputStream decoded = gzip ? new GZIPInputStream(raw) : raw;
             BufferedReader reader = new BufferedReader(new InputStreamReader(decoded, StandardCharsets.UTF_8))) {
            return parseBuffered(reader, consumer);
        }
    }

    /** Convenience method that reads an {@link InputStream} into an immutable list and closes {@code input}. */
    public List<LoadObservation> read(InputStream input, boolean gzip) throws IOException {
        List<LoadObservation> observations = new ArrayList<>();
        read(input, gzip, observations::add);
        return List.copyOf(observations);
    }

    /**
     * Streams CSV text from {@code reader} into {@code consumer}, returning the number of parsed observations.
     * Always closes {@code reader} on both normal completion and error.
     */
    public long read(Reader reader, Consumer<LoadObservation> consumer) throws IOException {
        Objects.requireNonNull(reader, "reader must not be null");
        Objects.requireNonNull(consumer, "consumer must not be null");
        try (BufferedReader buffered = reader instanceof BufferedReader existing
                ? existing
                : new BufferedReader(reader)) {
            return parseBuffered(buffered, consumer);
        }
    }

    /** Convenience method that reads CSV text from {@code reader} into an immutable list and closes {@code reader}. */
    public List<LoadObservation> read(Reader reader) throws IOException {
        List<LoadObservation> observations = new ArrayList<>();
        read(reader, observations::add);
        return List.copyOf(observations);
    }

    private long parseBuffered(BufferedReader reader, Consumer<LoadObservation> consumer) throws IOException {
        CsvRecordReader recordReader = new CsvRecordReader(reader);
        recordReader.skipOptionalUtf8Bom();
        List<String> headerFields = recordReader.nextRecord(1L);
        if (headerFields == null) {
            throw new IllegalArgumentException("CSV input is empty: missing header");
        }
        HeaderMapping header = HeaderMapping.from(headerFields);

        long count = 0L;
        long rowNumber = 2L;
        List<String> row;
        while ((row = recordReader.nextRecord(rowNumber)) != null) {
            if (row.size() != header.columnCount()) {
                throw new IllegalArgumentException(
                        "Row " + rowNumber + ": expected " + header.columnCount()
                                + " columns, found " + row.size());
            }
            consumer.accept(parseRow(row, header, rowNumber));
            count++;
            rowNumber++;
        }
        return count;
    }

    private static LoadObservation parseRow(List<String> row, HeaderMapping header, long rowNumber) {
        Instant instant = parseObservationInstant(row, header, rowNumber);
        String path = parseRequiredText(row.get(header.pathIndex()), COLUMN_PATH, rowNumber);
        OptionalInt status = parseOptionalStatus(row.get(header.statusIndex()), rowNumber);
        OptionalLong latencyMicros = parseOptionalLatency(row.get(header.latencyIndex()), rowNumber);
        Optional<String> requestId = header.optionalField(row, header.requestIdIndex());
        Optional<String> worker = header.optionalField(row, header.workerIndex());
        Optional<String> node = header.optionalField(row, header.nodeIndex());
        LoadObservation.ErrorKind errorKind = parseErrorKind(
                row.get(header.errorKindIndex()), header.faultLoadFormat(), rowNumber);

        try {
            return new LoadObservation(instant, path, status, latencyMicros, requestId, worker, node, errorKind);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Row " + rowNumber + ": " + e.getMessage(), e);
        }
    }

    private static Instant parseObservationInstant(List<String> row, HeaderMapping header, long rowNumber) {
        if (!header.faultLoadFormat()) {
            return parseInstant(row.get(header.instantIndex()), COLUMN_INSTANT, rowNumber);
        }
        if (header.startedAtIndex() >= 0) {
            String startedRaw = row.get(header.startedAtIndex()).strip();
            if (!startedRaw.isEmpty()) {
                return parseInstant(startedRaw, COLUMN_STARTED_AT, rowNumber);
            }
        }
        return parseInstant(row.get(header.scheduledAtIndex()), COLUMN_SCHEDULED_AT, rowNumber);
    }

    private static Instant parseInstant(String raw, String column, long rowNumber) {
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Row " + rowNumber + ", column '" + column + "': value is blank");
        }
        try {
            return Instant.parse(trimmed);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(
                    "Row " + rowNumber + ", column '" + column + "': invalid ISO-8601 instant '" + raw + "'", e);
        }
    }

    private static String parseRequiredText(String raw, String column, long rowNumber) {
        if (raw.isBlank()) {
            throw new IllegalArgumentException("Row " + rowNumber + ", column '" + column + "': value is blank");
        }
        return raw;
    }

    private static OptionalInt parseOptionalStatus(String raw, long rowNumber) {
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) {
            return OptionalInt.empty();
        }
        int code;
        try {
            code = Integer.parseInt(trimmed);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Row " + rowNumber + ", column '" + COLUMN_STATUS + "': invalid integer '" + raw + "'", e);
        }
        if (code < MIN_HTTP_STATUS || code > MAX_HTTP_STATUS) {
            throw new IllegalArgumentException(
                    "Row " + rowNumber + ", column '" + COLUMN_STATUS + "': HTTP status out of range 100..599: " + code);
        }
        return OptionalInt.of(code);
    }

    private static OptionalLong parseOptionalLatency(String raw, long rowNumber) {
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) {
            return OptionalLong.empty();
        }
        long micros;
        try {
            micros = Long.parseLong(trimmed);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Row " + rowNumber + ", column '" + COLUMN_LATENCY_US + "': invalid integer '" + raw + "'", e);
        }
        if (micros < 0L) {
            throw new IllegalArgumentException(
                    "Row " + rowNumber + ", column '" + COLUMN_LATENCY_US + "': must be non-negative: " + micros);
        }
        return OptionalLong.of(micros);
    }

    private static LoadObservation.ErrorKind parseErrorKind(String raw, boolean faultLoadFormat, long rowNumber) {
        String normalized = raw.strip().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            if (faultLoadFormat) {
                return LoadObservation.ErrorKind.NONE;
            }
            throw new IllegalArgumentException(
                    "Row " + rowNumber + ", column '" + COLUMN_ERROR_KIND + "': value is blank");
        }
        return switch (normalized) {
            case "none" -> LoadObservation.ErrorKind.NONE;
            case "http_error" -> LoadObservation.ErrorKind.HTTP_ERROR;
            case "timeout" -> LoadObservation.ErrorKind.TIMEOUT;
            case "connection_error" -> LoadObservation.ErrorKind.CONNECTION_ERROR;
            case "saturated" -> LoadObservation.ErrorKind.SATURATED;
            case "cancelled" -> LoadObservation.ErrorKind.CANCELLED;
            default -> throw new IllegalArgumentException(
                    "Row " + rowNumber + ", column '" + COLUMN_ERROR_KIND + "': unknown error_kind '" + raw + "'");
        };
    }

    private record HeaderMapping(
            int columnCount,
            boolean faultLoadFormat,
            int instantIndex,
            int scheduledAtIndex,
            int startedAtIndex,
            int pathIndex,
            int statusIndex,
            int latencyIndex,
            int requestIdIndex,
            int workerIndex,
            int nodeIndex,
            int errorKindIndex) {

        static HeaderMapping from(List<String> rawHeaders) {
            if (rawHeaders.isEmpty() || (rawHeaders.size() == 1 && rawHeaders.getFirst().isBlank())) {
                throw new IllegalArgumentException("Row 1 (header): header is empty");
            }
            Map<String, Integer> indices = new LinkedHashMap<>();
            for (int i = 0; i < rawHeaders.size(); i++) {
                String name = rawHeaders.get(i).strip();
                if (name.isEmpty()) {
                    throw new IllegalArgumentException(
                            "Row 1 (header), column " + (i + 1) + ": blank column name");
                }
                if (indices.putIfAbsent(name, i) != null) {
                    throw new IllegalArgumentException(
                            "Row 1 (header): duplicate column '" + name + "'");
                }
            }
            List<String> missing = new ArrayList<>();
            boolean hasInstant = indices.containsKey(COLUMN_INSTANT);
            boolean hasScheduledAt = indices.containsKey(COLUMN_SCHEDULED_AT);
            if (!hasInstant && !hasScheduledAt) {
                missing.add(COLUMN_INSTANT);
            }
            for (String column : COMMON_MANDATORY_COLUMNS) {
                if (!indices.containsKey(column)) {
                    missing.add(column);
                }
            }
            if (!missing.isEmpty()) {
                throw new IllegalArgumentException(
                        "Row 1 (header): missing mandatory columns " + missing);
            }
            boolean faultLoad = !hasInstant && hasScheduledAt;
            return new HeaderMapping(
                    rawHeaders.size(),
                    faultLoad,
                    indices.getOrDefault(COLUMN_INSTANT, -1),
                    indices.getOrDefault(COLUMN_SCHEDULED_AT, -1),
                    indices.getOrDefault(COLUMN_STARTED_AT, -1),
                    indices.get(COLUMN_PATH),
                    indices.get(COLUMN_STATUS),
                    indices.get(COLUMN_LATENCY_US),
                    indices.getOrDefault(COLUMN_REQUEST_ID, -1),
                    indices.getOrDefault(COLUMN_WORKER, -1),
                    indices.getOrDefault(COLUMN_NODE, -1),
                    indices.get(COLUMN_ERROR_KIND));
        }

        Optional<String> optionalField(List<String> row, int index) {
            if (index < 0) {
                return Optional.empty();
            }
            String value = row.get(index);
            return value.isBlank() ? Optional.empty() : Optional.of(value);
        }
    }

    private static final class CsvRecordReader {

        private final BufferedReader reader;
        private int pushedBack = -2;

        CsvRecordReader(BufferedReader reader) {
            this.reader = reader;
        }

        void skipOptionalUtf8Bom() throws IOException {
            int first = readChar();
            if (first != -1 && first != UTF8_BOM) {
                pushBack(first);
            }
        }

        List<String> nextRecord(long rowNumber) throws IOException {
            int first = readChar();
            if (first == -1) {
                return null;
            }
            pushBack(first);

            List<String> fields = new ArrayList<>();
            StringBuilder current = new StringBuilder();
            boolean inQuotes = false;
            boolean fieldStarted = false;
            boolean afterClosingQuote = false;

            while (true) {
                int ch = readChar();
                if (inQuotes) {
                    if (ch == -1) {
                        throw new IllegalArgumentException(
                                "Row " + rowNumber + ", column " + (fields.size() + 1) + ": unclosed quoted field");
                    }
                    if (ch == '"') {
                        int next = readChar();
                        if (next == '"') {
                            current.append('"');
                        } else {
                            inQuotes = false;
                            afterClosingQuote = true;
                            pushBack(next);
                        }
                    } else {
                        current.append((char) ch);
                    }
                    continue;
                }

                if (ch == -1) {
                    fields.add(current.toString());
                    return fields;
                }
                if (ch == ',') {
                    fields.add(current.toString());
                    current.setLength(0);
                    fieldStarted = false;
                    afterClosingQuote = false;
                    continue;
                }
                if (ch == '\r') {
                    int next = readChar();
                    if (next != '\n' && next != -1) {
                        pushBack(next);
                    }
                    fields.add(current.toString());
                    return fields;
                }
                if (ch == '\n') {
                    fields.add(current.toString());
                    return fields;
                }
                if (afterClosingQuote) {
                    throw new IllegalArgumentException(
                            "Row " + rowNumber + ", column " + (fields.size() + 1)
                                    + ": unexpected character '" + (char) ch + "' after closing quote");
                }
                if (ch == '"') {
                    if (fieldStarted) {
                        throw new IllegalArgumentException(
                                "Row " + rowNumber + ", column " + (fields.size() + 1)
                                        + ": unexpected quote in unquoted field");
                    }
                    inQuotes = true;
                    fieldStarted = true;
                    continue;
                }
                fieldStarted = true;
                current.append((char) ch);
            }
        }

        private int readChar() throws IOException {
            if (pushedBack != -2) {
                int value = pushedBack;
                pushedBack = -2;
                return value;
            }
            return reader.read();
        }

        private void pushBack(int ch) {
            pushedBack = ch;
        }
    }
}
