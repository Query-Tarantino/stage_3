package org.ulpgc.tarantino.bench.trace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TraceRunLayoutTest {

    @Test
    void resolvesRunLevelLayoutWithoutTrialInDeterministicOrder(@TempDir Path runDir) throws IOException {
        writeFile(runDir.resolve("logs/n2/worker.log"), "role name=query from=STOPPED to=ACTIVE assignment=1 at=2026-12-08T10:00:00Z worker=n2-w1 node=n2\n");
        writeFile(runDir.resolve("logs/n1/control.log"), "leader event=acquired\n");
        writeGzip(runDir.resolve("logs/n1/worker.log.gz"), "role name=query from=STARTING to=ACTIVE assignment=1 at=2026-12-08T10:00:01Z worker=n1-w1 node=n1\n");
        writeGzip(runDir.resolve("gateway/n2.log.gz"), "routing upstream=query_ready members=10.0.0.11:7000 at=2026-12-08T10:00:00Z gateway=n2\n");
        writeFile(runDir.resolve("gateway/n1.log"), "routing upstream=query_ready members=10.0.0.11:7000 at=2026-12-08T10:00:00Z gateway=n1\n");
        writeGzip(runDir.resolve("load/fault-load.csv.gz"),
                "instant,path,status,latency_us,request_id,worker,node,index_version,computed_by,error_kind\n"
                        + "2026-12-08T10:00:02Z,/documents/love,200,4500,req-1,n1-w1,n1,1,local,none\n");
        writeFile(runDir.resolve("trace-cases.json"),
                "{ \"cases\": [{ \"kind\": \"join\", \"repetition\": 1, \"counted\": true, \"instance\": \"n4-w1\", \"command_at\": \"2026-12-08T10:00:00Z\" }] }\n");

        TraceRunLayout layout = TraceRunLayout.forRun(runDir);

        assertEquals(Optional.empty(), layout.trial());
        assertEquals(runDir.resolve("manifest.json"), layout.manifestFile());
        assertEquals(runDir.resolve("trace-cases.json"), layout.traceCasesFile());
        assertEquals(1, TraceCasesReader.read(layout.traceCasesFile()).size());

        List<TraceRunLayout.WorkerLogFile> workerLogs = layout.workerLogs();
        assertEquals(3, workerLogs.size());
        assertEquals(new TraceRunLayout.WorkerLogFile("n1", "control", runDir.resolve("logs/n1/control.log")), workerLogs.get(0));
        assertEquals(new TraceRunLayout.WorkerLogFile("n1", "worker", runDir.resolve("logs/n1/worker.log.gz")), workerLogs.get(1));
        assertEquals(new TraceRunLayout.WorkerLogFile("n2", "worker", runDir.resolve("logs/n2/worker.log")), workerLogs.get(2));

        List<TraceRunLayout.GatewayLogFile> gatewayLogs = layout.gatewayLogs();
        assertEquals(2, gatewayLogs.size());
        assertEquals(new TraceRunLayout.GatewayLogFile("n1", runDir.resolve("gateway/n1.log")), gatewayLogs.get(0));
        assertEquals(new TraceRunLayout.GatewayLogFile("n2", runDir.resolve("gateway/n2.log.gz")), gatewayLogs.get(1));

        Path loadFile = layout.faultLoadCsv().orElseThrow();
        assertEquals(runDir.resolve("load/fault-load.csv.gz"), loadFile);

        List<LoadObservation> loadObservations = new LoadCsvReader().readFile(loadFile);
        assertEquals(1, loadObservations.size());
        assertEquals(1, new WorkerEventParser().parseFile(workerLogs.get(1).path()).roleEvents().size());
        assertEquals(1, new GatewayLogParser().parseFile(gatewayLogs.get(1).path()).routingEntries().size());
    }

    @Test
    void resolvesTrialScopedLayoutWithoutMixingOtherTrialsOrLevels(@TempDir Path runDir) throws IOException {
        writeFile(runDir.resolve("logs/W3-local-r1/n1/worker.log"), "line\n");
        writeFile(runDir.resolve("logs/W3-local-r1/n3/worker.log"), "line\n");
        writeFile(runDir.resolve("logs/W3-local-r2/n1/worker.log"), "other trial\n");
        writeFile(runDir.resolve("logs/n1/worker.log"), "run level\n");

        writeGzip(runDir.resolve("gateway/W3-local-r1/n1.log.gz"), "line\n");
        writeGzip(runDir.resolve("gateway/W3-local-r2/n1.log.gz"), "other trial\n");
        writeGzip(runDir.resolve("gateway/n1.log.gz"), "run level\n");

        writeFile(runDir.resolve("load/W3-local-r1-measure.csv"), "header\n");
        writeGzip(runDir.resolve("load/W3-local-r1-warmup.csv.gz"), "header\n");

        TraceRunLayout layout = TraceRunLayout.forTrial(runDir, "W3-local-r1");

        assertEquals(Optional.of("W3-local-r1"), layout.trial());
        assertEquals(runDir.resolve("manifest.json"), layout.manifestFile());

        List<TraceRunLayout.WorkerLogFile> workerLogs = layout.workerLogs();
        assertEquals(List.of(
                new TraceRunLayout.WorkerLogFile("n1", "worker", runDir.resolve("logs/W3-local-r1/n1/worker.log")),
                new TraceRunLayout.WorkerLogFile("n3", "worker", runDir.resolve("logs/W3-local-r1/n3/worker.log"))),
                workerLogs);

        List<TraceRunLayout.GatewayLogFile> gatewayLogs = layout.gatewayLogs();
        assertEquals(List.of(
                new TraceRunLayout.GatewayLogFile("n1", runDir.resolve("gateway/W3-local-r1/n1.log.gz"))),
                gatewayLogs);

        assertEquals(Optional.of(runDir.resolve("load/W3-local-r1-measure.csv")), layout.trialLoadCsv("measure"));
        assertEquals(Optional.of(runDir.resolve("load/W3-local-r1-warmup.csv.gz")), layout.trialLoadCsv("warmup"));
        assertEquals(Optional.empty(), layout.trialLoadCsv("missing"));
    }

    @Test
    void doesNotRecurseIntoNestedDirectoriesAndIgnoresNonLogFiles(@TempDir Path runDir) throws IOException {
        writeFile(runDir.resolve("logs/n1/worker.log"), "ok\n");
        writeFile(runDir.resolve("logs/n1/nested/worker2.log"), "must be ignored\n");
        writeFile(runDir.resolve("logs/n1/README.txt"), "must be ignored\n");
        writeFile(runDir.resolve("logs/n1/.log"), "must be ignored\n");
        writeFile(runDir.resolve("logs/stray.log"), "must be ignored\n");

        writeFile(runDir.resolve("gateway/n1.log"), "ok\n");
        writeFile(runDir.resolve("gateway/nested/n2.log"), "must be ignored\n");
        writeFile(runDir.resolve("gateway/notes.txt"), "must be ignored\n");
        writeFile(runDir.resolve("gateway/.log.gz"), "must be ignored\n");

        TraceRunLayout layout = TraceRunLayout.forRun(runDir);

        assertEquals(List.of(new TraceRunLayout.WorkerLogFile("n1", "worker", runDir.resolve("logs/n1/worker.log"))),
                layout.workerLogs());
        assertEquals(List.of(new TraceRunLayout.GatewayLogFile("n1", runDir.resolve("gateway/n1.log"))),
                layout.gatewayLogs());
    }

    @Test
    void returnsEmptyResultsWhenDirectoriesAreAbsent(@TempDir Path runDir) throws IOException {
        TraceRunLayout layout = TraceRunLayout.forRun(runDir);

        assertEquals(List.of(), layout.workerLogs());
        assertEquals(List.of(), layout.gatewayLogs());
        assertEquals(Optional.empty(), layout.faultLoadCsv());
    }

    @Test
    void rejectsAmbiguousPlainAndCompressedDuplicates(@TempDir Path runDir) throws IOException {
        writeFile(runDir.resolve("logs/n1/worker.log"), "plain\n");
        writeGzip(runDir.resolve("logs/n1/worker.log.gz"), "gz\n");
        TraceRunLayout layout = TraceRunLayout.forRun(runDir);

        IllegalStateException workerDup = assertThrows(IllegalStateException.class, layout::workerLogs);
        assertTrue(workerDup.getMessage().contains("n1/worker"));

        writeFile(runDir.resolve("gateway/n1.log"), "plain\n");
        writeGzip(runDir.resolve("gateway/n1.log.gz"), "gz\n");
        IllegalStateException gatewayDup = assertThrows(IllegalStateException.class, layout::gatewayLogs);
        assertTrue(gatewayDup.getMessage().contains("n1"));

        writeFile(runDir.resolve("load/fault-load.csv"), "plain\n");
        writeGzip(runDir.resolve("load/fault-load.csv.gz"), "gz\n");
        IllegalStateException faultLoadDup = assertThrows(IllegalStateException.class, layout::faultLoadCsv);
        assertTrue(faultLoadDup.getMessage().contains("fault-load"));

        writeFile(runDir.resolve("load/t1-measure.csv"), "plain\n");
        writeGzip(runDir.resolve("load/t1-measure.csv.gz"), "gz\n");
        TraceRunLayout trialLayout = TraceRunLayout.forTrial(runDir, "t1");
        IllegalStateException trialLoadDup = assertThrows(IllegalStateException.class, () -> trialLayout.trialLoadCsv("measure"));
        assertTrue(trialLoadDup.getMessage().contains("t1-measure"));
    }

    @Test
    void rejectsNonDirectoryPathsAndInvalidTrialPhaseUsage(@TempDir Path runDir) throws IOException {
        writeFile(runDir.resolve("logs"), "not a dir");
        writeFile(runDir.resolve("gateway"), "not a dir");
        writeFile(runDir.resolve("load"), "not a dir");
        TraceRunLayout layout = TraceRunLayout.forRun(runDir);

        assertThrows(IllegalArgumentException.class, layout::workerLogs);
        assertThrows(IllegalArgumentException.class, layout::gatewayLogs);
        assertThrows(IllegalArgumentException.class, layout::faultLoadCsv);
        assertThrows(IllegalStateException.class, () -> layout.trialLoadCsv("measure"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", ".", "..", "a/b", "a\\b", "../escape"})
    void rejectsInvalidTrialAndPhaseSegments(String invalidSegment, @TempDir Path runDir) {
        assertThrows(IllegalArgumentException.class, () -> TraceRunLayout.forTrial(runDir, invalidSegment));

        TraceRunLayout validTrial = TraceRunLayout.forTrial(runDir, "trial-1");
        assertThrows(IllegalArgumentException.class, () -> validTrial.trialLoadCsv(invalidSegment));
    }

    @Test
    void handlesRelativeRunPathsEmptyFilesAndCaseInsensitiveExtensions(@TempDir Path tempDir) throws IOException {
        Path nested = tempDir.resolve("runs/run-1");
        writeFile(nested.resolve("logs/n1/worker.LOG"), "");
        writeGzip(nested.resolve("gateway/n1.LOG.GZ"), "");
        writeFile(nested.resolve("load/fault-load.csv"), "");

        Path relativeRunDir = tempDir.toAbsolutePath().relativize(nested.toAbsolutePath());
        Path resolvedRelative = tempDir.resolve(relativeRunDir);
        TraceRunLayout layout = TraceRunLayout.forRun(resolvedRelative);

        assertEquals(1, layout.workerLogs().size());
        assertEquals("worker", layout.workerLogs().getFirst().process());
        assertEquals(1, layout.gatewayLogs().size());
        assertEquals("n1", layout.gatewayLogs().getFirst().node());
        assertTrue(layout.faultLoadCsv().isPresent());

        writeGzip(nested.resolve("logs/n1/worker.log.gz"), "duplicate");
        assertThrows(IllegalStateException.class, layout::workerLogs);
    }

    private static void writeFile(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }

    private static void writeGzip(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        try (Writer writer = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(path)), StandardCharsets.UTF_8)) {
            writer.write(content);
        }
    }
}
