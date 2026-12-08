package org.ulpgc.tarantino.bench.faultload;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaultLoadCsvWriterTest {

    private static final Instant T0 = Instant.parse("2026-12-08T12:00:00.000Z");

    @TempDir
    Path tempDir;

    @Test
    void writesHeaderAndFlushesEverySampleLiveBeforeCompressingOnCleanClose() throws IOException {
        Path runDir = tempDir.resolve("run-clean");
        FaultLoadCsvWriter writer = FaultLoadCsvWriter.openInRunDirectory(runDir);
        Path liveCsv = runDir.resolve("load").resolve("fault-load.csv");
        Path compressedCsv = runDir.resolve("load").resolve("fault-load.csv.gz");

        assertTrue(Files.exists(liveCsv));
        assertFalse(Files.exists(compressedCsv));
        assertEquals(List.of(FaultLoadCsvWriter.HEADER), Files.readAllLines(liveCsv, StandardCharsets.UTF_8));

        FaultLoadSample normalOk = new FaultLoadSample(
                1L,
                "/documents/sherlock+holmes",
                T0,
                Optional.of(T0.plusMillis(2)),
                T0.plusMillis(14),
                OptionalInt.of(200),
                OptionalLong.of(12_000L),
                Optional.of("req-1"),
                Optional.of("worker-1"),
                Optional.of("node-a"),
                Optional.of("v3"),
                FaultLoadSample.Outcome.COMPLETED,
                WorkloadSelector.RequestKind.NORMAL,
                ProbeValidationResult.notApplicable());

        FaultLoadSample probeOk = new FaultLoadSample(
                2L,
                "/documents/watson",
                T0.plusMillis(20),
                Optional.of(T0.plusMillis(21)),
                T0.plusMillis(35),
                OptionalInt.of(200),
                OptionalLong.of(14_000L),
                Optional.of("req-2"),
                Optional.of("worker-2"),
                Optional.of("node-b"),
                Optional.of("v3"),
                FaultLoadSample.Outcome.COMPLETED,
                WorkloadSelector.RequestKind.PROBE,
                ProbeValidationResult.valid(2, List.of(10, 20)));

        writer.onSample(normalOk);
        List<String> liveAfterFirst = Files.readAllLines(liveCsv, StandardCharsets.UTF_8);
        assertEquals(2, liveAfterFirst.size());
        assertEquals(
                "2026-12-08T12:00:00Z,2026-12-08T12:00:00.002Z,2026-12-08T12:00:00.014Z,/documents/sherlock+holmes,query,200,12000,req-1,worker-1,node-a,v3,,",
                liveAfterFirst.get(1));

        writer.onSample(probeOk);
        assertEquals(2L, writer.writtenSampleCount());
        assertEquals(3, Files.readAllLines(liveCsv, StandardCharsets.UTF_8).size());

        writer.close();
        writer.close();

        assertTrue(writer.isClosed());
        assertFalse(writer.isAborted());
        assertFalse(Files.exists(liveCsv));
        assertTrue(Files.exists(compressedCsv));

        List<String> compressedLines = readGzipLines(compressedCsv);
        assertEquals(3, compressedLines.size());
        assertEquals(FaultLoadCsvWriter.HEADER, compressedLines.get(0));
        assertEquals(
                "2026-12-08T12:00:00.020Z,2026-12-08T12:00:00.021Z,2026-12-08T12:00:00.035Z,/documents/watson,probe,200,14000,req-2,worker-2,node-b,v3,,ok",
                compressedLines.get(2));
        assertThrows(IllegalStateException.class, () -> writer.onSample(normalOk));
    }

    @Test
    void mapsEveryOutcomeAndProbeStatusAndEscapesRfc4180Fields() throws IOException {
        Path runDir = tempDir.resolve("run-mappings");
        try (FaultLoadCsvWriter writer = FaultLoadCsvWriter.openInRunDirectory(runDir)) {
            writer.onSample(new FaultLoadSample(
                    1L,
                    "/documents/a",
                    T0,
                    Optional.of(T0.plusMillis(1)),
                    T0.plusMillis(10),
                    OptionalInt.of(503),
                    OptionalLong.of(9_000L),
                    Optional.of("req,\"quoted\""),
                    Optional.of("w1,w2"),
                    Optional.of("node-a"),
                    Optional.empty(),
                    FaultLoadSample.Outcome.HTTP_ERROR,
                    WorkloadSelector.RequestKind.PROBE,
                    ProbeValidationResult.notApplicable()));

            writer.onSample(new FaultLoadSample(
                    2L,
                    "/documents/b",
                    T0,
                    Optional.of(T0.plusMillis(1)),
                    T0.plusSeconds(5),
                    OptionalInt.empty(),
                    OptionalLong.of(4_999_000L),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    FaultLoadSample.Outcome.TIMEOUT,
                    WorkloadSelector.RequestKind.NORMAL,
                    ProbeValidationResult.notApplicable()));

            writer.onSample(new FaultLoadSample(
                    3L,
                    "/documents/c",
                    T0,
                    Optional.of(T0.plusMillis(1)),
                    T0.plusMillis(50),
                    OptionalInt.empty(),
                    OptionalLong.of(49_000L),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    FaultLoadSample.Outcome.CONNECTION_ERROR,
                    WorkloadSelector.RequestKind.NORMAL,
                    ProbeValidationResult.notApplicable()));

            writer.onSample(new FaultLoadSample(
                    4L,
                    "/documents/d",
                    T0,
                    Optional.empty(),
                    T0.plusMillis(1),
                    OptionalInt.empty(),
                    OptionalLong.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    FaultLoadSample.Outcome.SATURATED,
                    WorkloadSelector.RequestKind.NORMAL,
                    ProbeValidationResult.notApplicable()));

            writer.onSample(new FaultLoadSample(
                    5L,
                    "/documents/e",
                    T0,
                    Optional.empty(),
                    T0.plusMillis(2),
                    OptionalInt.empty(),
                    OptionalLong.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    FaultLoadSample.Outcome.CANCELLED,
                    WorkloadSelector.RequestKind.PROBE,
                    ProbeValidationResult.notApplicable()));

            writer.onSample(probeWithResult(6L, ProbeValidationResult.mismatch(
                    ProbeValidationResult.Status.INCORRECT_TOTAL, 1, List.of(10), "total mismatch")));
            writer.onSample(probeWithResult(7L, ProbeValidationResult.mismatch(
                    ProbeValidationResult.Status.INCORRECT_BOOK_IDS, 2, List.of(20, 10), "order mismatch")));
            writer.onSample(probeWithResult(8L, ProbeValidationResult.mismatch(
                    ProbeValidationResult.Status.INCORRECT_TOTAL_AND_BOOK_IDS, 1, List.of(99), "both mismatch")));
            writer.onSample(probeWithResult(9L, ProbeValidationResult.invalidBody("malformed json")));
        }

        List<String> lines = readGzipLines(runDir.resolve("load").resolve("fault-load.csv.gz"));
        assertEquals(10, lines.size());
        assertEquals(
                "2026-12-08T12:00:00Z,2026-12-08T12:00:00.001Z,2026-12-08T12:00:00.010Z,/documents/a,probe,503,9000,\"req,\"\"quoted\"\"\",\"w1,w2\",node-a,,http_error,",
                lines.get(1));
        assertTrue(lines.get(2).endsWith(",query,,4999000,,,,,timeout,"));
        assertTrue(lines.get(3).endsWith(",query,,49000,,,,,connection_error,"));
        assertEquals(
                "2026-12-08T12:00:00Z,,2026-12-08T12:00:00.001Z,/documents/d,query,,,,,,,saturated,",
                lines.get(4));
        assertEquals(
                "2026-12-08T12:00:00Z,,2026-12-08T12:00:00.002Z,/documents/e,probe,,,,,,,cancelled,",
                lines.get(5));
        assertTrue(lines.get(6).endsWith(",,incorrect_total"));
        assertTrue(lines.get(7).endsWith(",,incorrect_book_ids"));
        assertTrue(lines.get(8).endsWith(",,incorrect_total_and_book_ids"));
        assertTrue(lines.get(9).endsWith(",,invalid_body"));
    }

    @Test
    void abortLeavesUncompressedLiveCsvAndDoesNotCreateGzip() throws IOException {
        Path runDir = tempDir.resolve("run-aborted");
        FaultLoadCsvWriter writer = FaultLoadCsvWriter.openInRunDirectory(runDir);
        Path liveCsv = writer.liveFile();
        Path compressedCsv = writer.compressedFile();

        writer.onSample(new FaultLoadSample(
                1L,
                "/documents/alpha",
                T0,
                Optional.of(T0),
                T0.plusMillis(5),
                OptionalInt.of(200),
                OptionalLong.of(5_000L),
                Optional.of("req-abort"),
                Optional.of("w1"),
                Optional.of("n1"),
                Optional.of("v1"),
                FaultLoadSample.Outcome.COMPLETED,
                WorkloadSelector.RequestKind.NORMAL,
                ProbeValidationResult.notApplicable()));

        writer.abort();
        writer.close();

        assertTrue(writer.isClosed());
        assertTrue(writer.isAborted());
        assertTrue(Files.exists(liveCsv));
        assertFalse(Files.exists(compressedCsv));
        assertEquals(2, Files.readAllLines(liveCsv, StandardCharsets.UTF_8).size());
    }

    @Test
    void rejectsIdenticalLiveAndCompressedPaths() {
        Path samePath = tempDir.resolve("fault-load.csv");
        assertThrows(IllegalArgumentException.class, () -> FaultLoadCsvWriter.open(samePath, samePath));
    }

    @Test
    void integratesWithOpenLoopLoadGeneratorAcrossNormalAndProbeRequests() throws IOException {
        Path runDir = tempDir.resolve("run-e2e");
        WorkloadSelector selector = WorkloadSelector.queriesAndProbes(
                List.of("/documents/alpha", "/documents/beta", "/documents/gamma", "/documents/delta"),
                ProbeCatalog.of(List.of(new ExpectedProbe("watson", 1, List.of(42)))));
        FaultLoadConfig config = FaultLoadConfig.dropOnSaturation(
                100.0,
                Optional.of(Duration.ofSeconds(1)),
                Duration.ofSeconds(2),
                16);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        FaultLoadClient stubClient = (path, timeout) -> new FaultLoadClient.HttpReply(
                200,
                Optional.of("req-ok"),
                Optional.of("worker-1"),
                Optional.of("node-1"),
                Optional.of("v7"),
                Optional.of("{\"total\":1,\"results\":[{\"book_id\":42}]}"));

        FaultLoadCsvWriter writer = FaultLoadCsvWriter.openInRunDirectory(runDir);
        OpenLoopLoadGenerator.RunSummary summary;
        try (OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                config,
                selector,
                new ProbeResponseValidator(),
                stubClient,
                writer,
                Clock.fixed(T0, ZoneOffset.UTC),
                scheduler,
                executor)) {
            generator.start();
            for (int i = 0; i < 5; i++) {
                scheduler.fireTick();
            }
            summary = generator.stop();
        } finally {
            executor.shutdownNow();
        }

        assertEquals(5L, summary.scheduledCount());
        assertEquals(5L, summary.completedCount());
        assertEquals(0L, summary.incorrectProbeCount());
        assertEquals(5L, writer.writtenSampleCount());
        assertFalse(Files.exists(writer.liveFile()));
        assertTrue(Files.exists(writer.compressedFile()));

        List<String> lines = readGzipLines(writer.compressedFile());
        assertEquals(6, lines.size());
        long queryRows = lines.stream().skip(1).filter(line -> line.contains(",query,200,")).count();
        long probeRows = lines.stream().skip(1).filter(line -> line.contains(",probe,200,") && line.endsWith(",,ok")).count();
        assertEquals(4L, queryRows);
        assertEquals(1L, probeRows);
    }

    private static FaultLoadSample probeWithResult(long sequence, ProbeValidationResult result) {
        return new FaultLoadSample(
                sequence,
                "/documents/probe",
                T0,
                Optional.of(T0.plusMillis(1)),
                T0.plusMillis(5),
                OptionalInt.of(200),
                OptionalLong.of(4_000L),
                Optional.of("req-" + sequence),
                Optional.of("w1"),
                Optional.of("n1"),
                Optional.of("v1"),
                FaultLoadSample.Outcome.COMPLETED,
                WorkloadSelector.RequestKind.PROBE,
                result);
    }

    private static List<String> readGzipLines(Path gzipPath) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(gzipPath)), StandardCharsets.UTF_8))) {
            return reader.lines().toList();
        }
    }

    private static final class ManualTickScheduler implements OpenLoopLoadGenerator.TickScheduler {

        private final List<Runnable> actions = new CopyOnWriteArrayList<>();

        @Override
        public AutoCloseable scheduleAtFixedRate(Runnable tickAction, Duration interval) {
            actions.add(tickAction);
            return () -> actions.remove(tickAction);
        }

        void fireTick() {
            for (Runnable action : actions) {
                action.run();
            }
        }

        @Override
        public void shutdownNow() {
            actions.clear();
        }
    }
}
