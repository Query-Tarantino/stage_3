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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
    void writesSequenceFirstAndFlushesEverySampleLiveBeforeCompressingOnCleanClose() throws IOException {
        Path runDir = tempDir.resolve("run-clean");
        FaultLoadCsvWriter writer = FaultLoadCsvWriter.openInRunDirectory(runDir);
        Path liveCsv = runDir.resolve("load").resolve("fault-load.csv");
        Path compressedCsv = runDir.resolve("load").resolve("fault-load.csv.gz");

        assertTrue(Files.exists(liveCsv));
        assertFalse(Files.exists(compressedCsv));
        assertEquals(FaultLoadCsvWriter.HEADER, Files.readAllLines(liveCsv, StandardCharsets.UTF_8).getFirst());
        assertEquals(14, FaultLoadCsvWriter.HEADER.split(",", -1).length);
        assertEquals(0L, writer.contiguousSequenceEnd());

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
        assertEquals(1L, writer.contiguousSequenceEnd());
        assertEquals(
                "1,2026-12-08T12:00:00Z,2026-12-08T12:00:00.002Z,2026-12-08T12:00:00.014Z,/documents/sherlock+holmes,query,200,12000,req-1,worker-1,node-a,v3,,",
                liveAfterFirst.get(1));

        writer.onSample(probeOk);
        assertEquals(2L, writer.writtenSampleCount());
        assertEquals(2L, writer.contiguousSequenceEnd());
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
                "2,2026-12-08T12:00:00.020Z,2026-12-08T12:00:00.021Z,2026-12-08T12:00:00.035Z,/documents/watson,probe,200,14000,req-2,worker-2,node-b,v3,,ok",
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
                "1,2026-12-08T12:00:00Z,2026-12-08T12:00:00.001Z,2026-12-08T12:00:00.010Z,/documents/a,probe,503,9000,\"req,\"\"quoted\"\"\",\"w1,w2\",node-a,,http_error,",
                lines.get(1));
        assertTrue(lines.get(2).startsWith("2,") && lines.get(2).endsWith(",query,,4999000,,,,,timeout,"));
        assertTrue(lines.get(3).startsWith("3,") && lines.get(3).endsWith(",query,,49000,,,,,connection_error,"));
        assertEquals(
                "4,2026-12-08T12:00:00Z,,2026-12-08T12:00:00.001Z,/documents/d,query,,,,,,,saturated,",
                lines.get(4));
        assertEquals(
                "5,2026-12-08T12:00:00Z,,2026-12-08T12:00:00.002Z,/documents/e,probe,,,,,,,cancelled,",
                lines.get(5));
        assertTrue(lines.get(6).startsWith("6,") && lines.get(6).endsWith(",,incorrect_total"));
        assertTrue(lines.get(7).startsWith("7,") && lines.get(7).endsWith(",,incorrect_book_ids"));
        assertTrue(lines.get(8).startsWith("8,") && lines.get(8).endsWith(",,incorrect_total_and_book_ids"));
        assertTrue(lines.get(9).startsWith("9,") && lines.get(9).endsWith(",,invalid_body"));
    }

    @Test
    void preservesCompletionOrderWhenOutOfOrderAndTracksContiguousPrefixForQuietLoad() throws IOException {
        Path runDir = tempDir.resolve("run-out-of-order");
        FaultLoadCsvWriter writer = FaultLoadCsvWriter.openInRunDirectory(runDir);

        writer.onSample(completedQuery(3L, T0.plusMillis(40), T0.plusMillis(45)));
        assertEquals(0L, writer.contiguousSequenceEnd());

        writer.onSample(completedQuery(1L, T0, T0.plusMillis(50)));
        assertEquals(1L, writer.contiguousSequenceEnd());

        writer.onSample(new FaultLoadSample(
                4L,
                "/documents/q4",
                T0.plusMillis(60),
                Optional.empty(),
                T0.plusMillis(60),
                OptionalInt.empty(),
                OptionalLong.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                FaultLoadSample.Outcome.SATURATED,
                WorkloadSelector.RequestKind.NORMAL,
                ProbeValidationResult.notApplicable()));
        assertEquals(1L, writer.contiguousSequenceEnd());

        writer.onSample(completedQuery(2L, T0.plusMillis(20), T0.plusMillis(80)));
        assertEquals(4L, writer.contiguousSequenceEnd());

        List<String> liveRows = Files.readAllLines(writer.liveFile(), StandardCharsets.UTF_8);
        assertEquals(List.of(3L, 1L, 4L, 2L), extractSequences(liveRows));

        writer.close();

        assertFalse(Files.exists(writer.liveFile()));
        assertTrue(Files.exists(writer.compressedFile()));
        List<String> gzipRows = readGzipLines(writer.compressedFile());
        assertEquals(List.of(3L, 1L, 4L, 2L), extractSequences(gzipRows));
    }

    @Test
    void refusesGzipFinalizationWhenSequenceHasAGapOrDuplicate() throws IOException {
        Path gapRunDir = tempDir.resolve("run-gap");
        FaultLoadCsvWriter gapWriter = FaultLoadCsvWriter.openInRunDirectory(gapRunDir);
        gapWriter.onSample(completedQuery(1L, T0, T0.plusMillis(5)));
        gapWriter.onSample(completedQuery(3L, T0.plusMillis(40), T0.plusMillis(45)));

        assertThrows(IllegalStateException.class, gapWriter::close);
        assertTrue(Files.exists(gapWriter.liveFile()));
        assertFalse(Files.exists(gapWriter.compressedFile()));

        Path dupRunDir = tempDir.resolve("run-dup");
        FaultLoadCsvWriter dupWriter = FaultLoadCsvWriter.openInRunDirectory(dupRunDir);
        dupWriter.onSample(completedQuery(1L, T0, T0.plusMillis(5)));
        assertThrows(IllegalArgumentException.class,
                () -> dupWriter.onSample(completedQuery(1L, T0, T0.plusMillis(6))));
        dupWriter.close();
        assertTrue(Files.exists(dupWriter.liveFile()));
        assertFalse(Files.exists(dupWriter.compressedFile()));
    }

    @Test
    void abortLeavesUncompressedLiveCsvAndDoesNotCreateGzip() throws IOException {
        Path runDir = tempDir.resolve("run-aborted");
        FaultLoadCsvWriter writer = FaultLoadCsvWriter.openInRunDirectory(runDir);
        Path liveCsv = writer.liveFile();
        Path compressedCsv = writer.compressedFile();

        writer.onSample(completedQuery(1L, T0, T0.plusMillis(5)));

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
    void openLoopGeneratorEmitsGapFreeSequenceAcrossOutOfOrderSaturatedAndCancelledTicks() throws Exception {
        Path runDir = tempDir.resolve("run-e2e-continuity");
        WorkloadSelector selector = WorkloadSelector.queriesAndProbes(
                List.of("/documents/slow", "/documents/fast", "/documents/cancelled", "/documents/saturated"),
                ProbeCatalog.of(List.of(new ExpectedProbe("watson", 1, List.of(42)))));
        FaultLoadConfig config = FaultLoadConfig.dropOnSaturation(
                50.0,
                Optional.of(Duration.ofSeconds(10)),
                Duration.ofSeconds(2),
                2);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        CountDownLatch slowStarted = new CountDownLatch(1);
        CountDownLatch releaseSlow = new CountDownLatch(1);
        CountDownLatch cancelledStarted = new CountDownLatch(1);

        FaultLoadClient stubClient = (path, timeout) -> {
            if (path.equals("/documents/slow")) {
                slowStarted.countDown();
                releaseSlow.await(5, TimeUnit.SECONDS);
                return new FaultLoadClient.HttpReply(
                        200,
                        Optional.of("req-slow"),
                        Optional.of("worker-1"),
                        Optional.of("node-1"),
                        Optional.of("v7"),
                        Optional.empty());
            }
            if (path.equals("/documents/cancelled")) {
                cancelledStarted.countDown();
                Thread.sleep(5_000L);
                return new FaultLoadClient.HttpReply(
                        200,
                        Optional.of("req-never"),
                        Optional.of("worker-1"),
                        Optional.of("node-1"),
                        Optional.of("v7"),
                        Optional.empty());
            }
            if (path.equals("/documents/watson")) {
                return new FaultLoadClient.HttpReply(
                        200,
                        Optional.of("req-probe"),
                        Optional.of("worker-2"),
                        Optional.of("node-2"),
                        Optional.of("v7"),
                        Optional.of("{\"total\":1,\"results\":[{\"book_id\":42}]}"));
            }
            return new FaultLoadClient.HttpReply(
                    200,
                    Optional.of("req-fast"),
                    Optional.of("worker-1"),
                    Optional.of("node-1"),
                    Optional.of("v7"),
                    Optional.empty());
        };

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

            scheduler.fireTick();
            assertTrue(slowStarted.await(2, TimeUnit.SECONDS));

            scheduler.fireTick();
            waitUntil(() -> writer.writtenSampleCount() == 1L && generator.activeTaskCount() == 1);
            assertEquals(0L, writer.contiguousSequenceEnd());

            scheduler.fireTick();
            assertTrue(cancelledStarted.await(2, TimeUnit.SECONDS));

            scheduler.fireTick();
            waitUntil(() -> writer.writtenSampleCount() == 2L);
            assertEquals(0L, writer.contiguousSequenceEnd());

            releaseSlow.countDown();
            waitUntil(() -> writer.writtenSampleCount() == 3L && generator.activeTaskCount() == 1);
            assertEquals(2L, writer.contiguousSequenceEnd());

            scheduler.fireTick();
            waitUntil(() -> writer.writtenSampleCount() == 4L && generator.activeTaskCount() == 1);
            assertEquals(2L, writer.contiguousSequenceEnd());

            summary = generator.cancel();
        } finally {
            executor.shutdownNow();
        }

        assertEquals(5L, summary.scheduledCount());
        assertEquals(5L, summary.accountedCount());
        assertEquals(1L, summary.saturatedCount());
        assertEquals(1L, summary.cancelledCount());
        assertEquals(3L, summary.completedCount());
        assertEquals(0L, summary.incorrectProbeCount());
        assertEquals(5L, writer.writtenSampleCount());
        assertEquals(5L, writer.contiguousSequenceEnd());
        assertFalse(Files.exists(writer.liveFile()));
        assertTrue(Files.exists(writer.compressedFile()));

        List<String> lines = readGzipLines(writer.compressedFile());
        assertEquals(6, lines.size());
        assertEquals(FaultLoadCsvWriter.HEADER, lines.getFirst());

        List<Long> writtenOrder = extractSequences(lines);
        assertEquals(List.of(2L, 4L, 1L, 5L, 3L), writtenOrder);
        assertEquals(Set.of(1L, 2L, 3L, 4L, 5L), new TreeSet<>(writtenOrder));

        String rowForSequence4 = lines.stream()
                .skip(1)
                .filter(line -> line.startsWith("4,"))
                .findFirst()
                .orElseThrow();
        String[] fields4 = rowForSequence4.split(",", -1);
        assertEquals(14, fields4.length);
        assertEquals("4", fields4[0]);
        assertEquals("", fields4[2]);
        assertEquals("query", fields4[5]);
        assertEquals("saturated", fields4[12]);

        String rowForSequence3 = lines.stream()
                .skip(1)
                .filter(line -> line.startsWith("3,"))
                .findFirst()
                .orElseThrow();
        String[] fields3 = rowForSequence3.split(",", -1);
        assertEquals(14, fields3.length);
        assertEquals("3", fields3[0]);
        assertEquals("cancelled", fields3[12]);

        String rowForSequence5 = lines.stream()
                .skip(1)
                .filter(line -> line.startsWith("5,"))
                .findFirst()
                .orElseThrow();
        String[] fields5 = rowForSequence5.split(",", -1);
        assertEquals(14, fields5.length);
        assertEquals("5", fields5[0]);
        assertEquals("probe", fields5[5]);
        assertEquals("200", fields5[6]);
        assertEquals("", fields5[12]);
        assertEquals("ok", fields5[13]);
    }

    private static FaultLoadSample completedQuery(long sequence, Instant scheduledAt, Instant completedAt) {
        return new FaultLoadSample(
                sequence,
                "/documents/q" + sequence,
                scheduledAt,
                Optional.of(scheduledAt),
                completedAt,
                OptionalInt.of(200),
                OptionalLong.of(Duration.between(scheduledAt, completedAt).toNanos() / 1_000L),
                Optional.of("req-" + sequence),
                Optional.of("w1"),
                Optional.of("n1"),
                Optional.of("v1"),
                FaultLoadSample.Outcome.COMPLETED,
                WorkloadSelector.RequestKind.NORMAL,
                ProbeValidationResult.notApplicable());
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

    private static List<Long> extractSequences(List<String> csvLines) {
        List<Long> sequences = new ArrayList<>();
        for (int i = 1; i < csvLines.size(); i++) {
            String line = csvLines.get(i);
            int comma = line.indexOf(',');
            sequences.add(Long.parseLong(line.substring(0, comma)));
        }
        return sequences;
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(10L);
        }
        assertTrue(condition.getAsBoolean(), "Condition did not become true within timeout");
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
