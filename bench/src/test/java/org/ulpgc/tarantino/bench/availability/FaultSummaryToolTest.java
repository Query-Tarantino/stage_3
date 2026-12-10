package org.ulpgc.tarantino.bench.availability;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.fault.FaultRun;
import org.ulpgc.tarantino.bench.integrity.IntegrityReport;
import org.ulpgc.tarantino.bench.manifest.CommandRunner;
import org.ulpgc.tarantino.bench.manifest.Manifest;
import org.ulpgc.tarantino.bench.stats.SummaryStats;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaultSummaryToolTest {

    private static final Instant FAILED_AT = Instant.parse("2026-12-09T10:00:10Z");
    private static final Instant RESTORED_AT = Instant.parse("2026-12-09T10:02:10Z");
    private static final CommandRunner GIT = command -> command.contains("--short") ? "abc1234"
            : command.contains("--abbrev-ref") ? "dev" : "";
    private static final String CLEAN_RUN = "20261209-100000-F1-one-node-local-r1-abc1234";
    private static final String BROKEN_RUN = "20261209-110000-F2-two-nodes-grid-r1-abc1234";
    private static final String PROCESS_RUN = "20261209-120000-P1-worker-process-grid-r1-abc1234";

    @TempDir
    Path runs;

    @Test
    void writesOneRowPerRunWithItsInterruptionAndDataLossIntoARunOfItsOwn() throws IOException {
        Path clean = faultRun(CLEAN_RUN, "F1-one-node", "local", List.of("n3"), true, 0, false);
        Path broken = faultRun(BROKEN_RUN, "F2-two-nodes", "grid", List.of("n3", "n4"), false, 12, true);
        Path process = faultRun(PROCESS_RUN, "P1-worker-process", "grid", List.of("n3"), FaultRun.PROCESS, true, 0, false);

        Path summary = FaultSummaryTool.summarize(List.of(clean, broken, process), GIT);

        assertTrue(summary.getFileName().toString().endsWith("-fault-summary-abc1234"), summary.toString());
        assertEquals(List.of(FaultSummaryRow.HEADER,
                        "F1-one-node,local," + CLEAN_RUN + ",W4,1,stop,yes,no,no",
                        "F2-two-nodes,grid," + BROKEN_RUN + ",W4,2,stop,no,yes,yes",
                        "P1-worker-process,grid," + PROCESS_RUN + ",W4,0,process,yes,no,no"),
                Files.readAllLines(summary.resolve(FaultSummaryTool.FILE_NAME)));
        assertEquals(List.of("bench", "fault-summary", clean.toString(), broken.toString(), process.toString()),
                Manifest.readFrom(summary).command());
    }

    @Test
    void refusesARunThatBenchAvailabilityHasNotReadAndLeavesNoSummary() throws IOException {
        Path clean = faultRun(CLEAN_RUN, "F1-one-node", "local", List.of("n3"), true, 0, false);
        Files.delete(clean.resolve(SummaryStats.FILE_NAME));

        assertThrows(RuntimeException.class, () -> FaultSummaryTool.summarize(List.of(clean), GIT));
        try (Stream<Path> listed = Files.list(runs)) {
            assertEquals(List.of(clean), listed.toList());
        }
    }

    private Path faultRun(String runId, String scenario, String design, List<String> stopped, boolean withinTolerance,
                          double unavailableDuring, boolean dataLoss) throws IOException {
        return faultRun(runId, scenario, design, stopped, "stop", withinTolerance, unavailableDuring, dataLoss);
    }

    private Path faultRun(String runId, String scenario, String design, List<String> stopped, String failureKind,
                          boolean withinTolerance, double unavailableDuring, boolean dataLoss) throws IOException {
        Path run = Files.createDirectories(runs.resolve(runId));
        Files.writeString(run.resolve(FaultRun.FILE_NAME), TarantinoJson.write(new FaultRun(scenario, design, "W4", stopped, failureKind,
                withinTolerance, FAILED_AT, RESTORED_AT, null)));
        String configuration = "scenario=" + scenario + ",design=" + design + ",period=";
        for (String period : List.of("before", "during", "after")) {
            double unavailable = period.equals("during") ? unavailableDuring : 0;
            append(run, PeriodFigures.UNAVAILABLE_SECONDS, configuration + period, unavailable);
            append(run, PeriodFigures.REQUESTS_FAILED, configuration + period, 0);
            append(run, PeriodFigures.REQUESTS_TIMEOUT, configuration + period, 0);
        }
        Files.writeString(run.resolve(IntegrityReport.FILE_NAME), TarantinoJson.write(Map.of("data_loss", dataLoss)));
        return run;
    }

    private static void append(Path run, String metric, String configuration, double value) throws IOException {
        SummaryStats.appendToSummary(run.resolve(SummaryStats.FILE_NAME), metric, configuration,
                SummaryStats.calculate(List.of(value)), "s");
    }
}
