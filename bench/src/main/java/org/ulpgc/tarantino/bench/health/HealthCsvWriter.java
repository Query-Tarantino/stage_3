package org.ulpgc.tarantino.bench.health;

import org.ulpgc.tarantino.bench.health.ConsulHealthClient.ConsulQueryException;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Row-by-row CSV writer for {@code health.csv} (SPEC §9).
 *
 * <p>Schema: {@code instant,worker_id,state,error_kind}. Every normal instance row maps {@code maintenance} and
 * {@code unknown} to {@code critical}; a poll Consul answered with no instances writes a row with only {@code instant}
 * ({@code <instant>,,,}); a failed poll writes {@code <instant>,,,<error_kind>}. Each poll is flushed immediately so
 * stopping {@code bench health} leaves complete lines on disk.
 */
public final class HealthCsvWriter implements HealthSampleSink {

    public static final String FILE_NAME = "health.csv";
    public static final String HEADER = "instant,worker_id,state,error_kind";

    private final BufferedWriter writer;
    private boolean closed;

    public HealthCsvWriter(Path file) throws IOException {
        if (file == null) {
            throw new IllegalArgumentException("Output file path is required");
        }
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        this.writer = Files.newBufferedWriter(
                file,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        this.writer.write(HEADER);
        this.writer.write('\n');
        this.writer.flush();
    }

    @Override
    public synchronized void onSnapshot(HealthSnapshot snapshot) throws IOException {
        if (closed || snapshot == null) {
            return;
        }
        String instant = snapshot.instant().toString();
        if (snapshot.instances().isEmpty()) {
            writer.write(instant);
            writer.write(",,,\n");
        } else {
            for (ServiceHealth instance : snapshot.instances()) {
                writer.write(instant);
                writer.write(',');
                writer.write(sanitize(instance.workerId()));
                writer.write(',');
                writer.write(formatState(instance.aggregateStatus()));
                writer.write(",\n");
            }
        }
        writer.flush();
    }

    @Override
    public synchronized void onError(HealthPollError error) throws IOException {
        if (closed || error == null) {
            return;
        }
        writer.write(error.instant().toString());
        writer.write(",,,");
        writer.write(formatErrorKind(error.kind()));
        writer.write('\n');
        writer.flush();
    }

    @Override
    public synchronized void close() throws IOException {
        if (!closed) {
            closed = true;
            writer.flush();
            writer.close();
        }
    }

    static String formatState(HealthStatus status) {
        if (status == null) {
            return HealthStatus.CRITICAL.value();
        }
        return switch (status) {
            case PASSING -> HealthStatus.PASSING.value();
            case WARNING -> HealthStatus.WARNING.value();
            case CRITICAL, MAINTENANCE, UNKNOWN -> HealthStatus.CRITICAL.value();
        };
    }

    static String formatErrorKind(ConsulQueryException.Kind kind) {
        if (kind == null) {
            return "connection_error";
        }
        return switch (kind) {
            case TIMEOUT -> "timeout";
            case CONNECTION_ERROR -> "connection_error";
            case HTTP_ERROR -> "http_error";
            case INVALID_RESPONSE -> "invalid_body";
        };
    }

    private static String sanitize(String field) {
        if (field == null || field.isEmpty()) {
            return "";
        }
        return field.replace(',', '_').replace('\r', ' ').replace('\n', ' ').trim();
    }
}
