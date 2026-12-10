package org.ulpgc.tarantino.bench.health;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.health.ConsulHealthClient.ConsulQueryException;
import org.ulpgc.tarantino.bench.health.HealthSampleSink.HealthPollError;
import org.ulpgc.tarantino.bench.health.HealthSampleSink.HealthSnapshot;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HealthCsvWriterTest {

    private static final Instant T0 = Instant.parse("2026-12-09T10:00:00.200Z");
    private static final Instant T1 = Instant.parse("2026-12-09T10:00:00.400Z");
    private static final Instant T2 = Instant.parse("2026-12-09T10:00:00.600Z");

    @Test
    void writesHeaderNormalStatesAndMaintenanceAsCritical(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve(HealthCsvWriter.FILE_NAME);
        try (HealthCsvWriter writer = new HealthCsvWriter(file)) {
            writer.onSnapshot(new HealthSnapshot(T0, ConsulHealthClient.DEFAULT_SERVICE, List.of(
                    service("n1-w1", HealthStatus.PASSING),
                    service("n2-w1", HealthStatus.WARNING),
                    service("n3-w1", HealthStatus.CRITICAL),
                    service("n4-w1", HealthStatus.MAINTENANCE),
                    service("n5-w1", HealthStatus.UNKNOWN))));
            List<String> flushedLines = Files.readAllLines(file);
            assertEquals(List.of(
                    "instant,worker_id,state,error_kind",
                    "2026-12-09T10:00:00.200Z,n1-w1,passing,",
                    "2026-12-09T10:00:00.200Z,n2-w1,warning,",
                    "2026-12-09T10:00:00.200Z,n3-w1,critical,",
                    "2026-12-09T10:00:00.200Z,n4-w1,critical,",
                    "2026-12-09T10:00:00.200Z,n5-w1,critical,"), flushedLines);
        }
    }

    @Test
    void writesRowWithOnlyInstantWhenConsulReturnsNoInstances(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve(HealthCsvWriter.FILE_NAME);
        try (HealthCsvWriter writer = new HealthCsvWriter(file)) {
            writer.onSnapshot(new HealthSnapshot(T0, ConsulHealthClient.DEFAULT_SERVICE, List.of(
                    service("n1-w1", HealthStatus.PASSING))));
            writer.onSnapshot(new HealthSnapshot(T1, ConsulHealthClient.DEFAULT_SERVICE, List.of()));
        }
        assertEquals(List.of(
                "instant,worker_id,state,error_kind",
                "2026-12-09T10:00:00.200Z,n1-w1,passing,",
                "2026-12-09T10:00:00.400Z,,,"), Files.readAllLines(file));
    }

    @Test
    void writesAllErrorKindsWithoutWorkerIdOrState(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve(HealthCsvWriter.FILE_NAME);
        try (HealthCsvWriter writer = new HealthCsvWriter(file)) {
            writer.onError(new HealthPollError(T0, ConsulHealthClient.DEFAULT_SERVICE,
                    ConsulQueryException.Kind.TIMEOUT, null, "timeout"));
            writer.onError(new HealthPollError(T1, ConsulHealthClient.DEFAULT_SERVICE,
                    ConsulQueryException.Kind.CONNECTION_ERROR, null, "refused"));
            writer.onError(new HealthPollError(T2, ConsulHealthClient.DEFAULT_SERVICE,
                    ConsulQueryException.Kind.HTTP_ERROR, 500, "500"));
            writer.onError(new HealthPollError(T2.plusMillis(200), ConsulHealthClient.DEFAULT_SERVICE,
                    ConsulQueryException.Kind.INVALID_RESPONSE, 200, "malformed"));
        }
        assertEquals(List.of(
                "instant,worker_id,state,error_kind",
                "2026-12-09T10:00:00.200Z,,,timeout",
                "2026-12-09T10:00:00.400Z,,,connection_error",
                "2026-12-09T10:00:00.600Z,,,http_error",
                "2026-12-09T10:00:00.800Z,,,invalid_body"), Files.readAllLines(file));
    }

    private static ServiceHealth service(String workerId, HealthStatus status) {
        return new ServiceHealth(
                workerId,
                "n1",
                "local",
                "10.0.0.1",
                8080,
                workerId + "-query",
                status,
                status,
                HealthStatus.PASSING,
                List.of());
    }
}
