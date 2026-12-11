package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.model.fault.FaultScenario;
import org.ulpgc.tarantino.devops.integrationtest.model.fault.FaultScenarios;
import org.ulpgc.tarantino.devops.integrationtest.ports.BackgroundTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.Ingestion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaultRunTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC);
    private static final FaultScenario TWO_NODES = FaultScenarios.named("F2-two-nodes").orElseThrow();

    @TempDir
    Path root;

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private final CollectedOutput output = new CollectedOutput();

    @BeforeEach
    void tranche2() throws IOException {
        Files.createDirectories(root.resolve("workload"));
        Files.write(root.resolve(FaultRun.TRANCHE_2), List.of("1342", "", "84"));
    }

    @Test
    void failsTheNodesUnderLoadWithWorkInFlightAndRestoresThemBeforeTheChecks() throws Exception {
        int exit = faultRun(Set.of()).run(TWO_NODES, "grid", List.of(1), List.of("integration-test.fault", "F2-two-nodes", "grid"), output);

        assertEquals(0, exit);
        assertEquals(List.of("open F2-two-nodes-grid-r1", "bench fault start F2-two-nodes grid W4 stop no n3 n4", "teardown",
                "deploy grid W4 {TARANTINO_CANDIDATES=tranche1_ids.txt}", "bench fault baseline", "checks equivalence --output", "bench integrity",
                "bench placement baseline", "start fault-load " + ScriptedGroup.PUBLIC_URL, "start health", "record",
                "ingest 1342 84 at " + ScriptedGroup.OPERATIONAL_URL, "bench wait PUBLISHED 2200 1800", "bench held " + ScriptedGroup.OPERATIONAL_URL + " n3 n4",
                "bench fault failed", "deployment.node-stop n3 n4", "bench fault restored", "deployment.node-restore n3 n4", "bench fault recovered",
                "stop ingestion", "stop fault-load", "stop health", "stop recording", "bench integrity", "checks equivalence --output",
                "bench placement recovered", "collect", "bench integrity work", "bench availability", "bench usage", "close"), steps);
    }

    @Test
    void anUnhealthyBaselineStopsTheRunWhichDoesNotCount() throws Exception {
        int exit = faultRun(Set.of("integrity")).run(TWO_NODES, "local", List.of(1), List.of(), output);

        assertEquals(1, exit);
        assertTrue(steps.stream().noneMatch(step -> step.startsWith("start") || step.startsWith("deployment.node")), steps.toString());
        assertEquals(List.of("collect", "close"), steps.subList(steps.size() - 2, steps.size()));
        assertTrue(output.lines.stream().anyMatch(line -> line.startsWith("Step 1: the baseline is not healthy")), output.lines.toString());
    }

    @Test
    void injectsNoFaultWhenTheWorkInFlightIsNeverReachedButStillStopsTheLoadAndCollects() throws Exception {
        int exit = faultRun(Set.of("PUBLISHED")).run(TWO_NODES, "grid", List.of(1), List.of(), output);

        assertEquals(1, exit);
        assertTrue(steps.stream().noneMatch(step -> step.startsWith("deployment.node")), steps.toString());
        assertTrue(steps.containsAll(List.of("stop fault-load", "stop health", "stop recording", "bench availability", "close")), steps.toString());
    }

    @Test
    void runsEachRepetitionInItsOwnRunAndPlansTheProcessOfAProcessFault() throws Exception {
        faultRun(Set.of()).run(TWO_NODES, "grid", List.of(2, 3), List.of(), output);

        assertEquals(2, steps.stream().filter(step -> step.startsWith("open F2-two-nodes-grid-r")).count());
        assertTrue(faultRun(Set.of()).plan(FaultScenarios.named("P1-worker-process").orElseThrow(), "local")
                .contains("Step 5: restored_at and deployment.process-start worker on n3 at once"));
    }

    private FaultRun faultRun(Set<String> failing) {
        return new FaultRun(new ScriptedGroup(steps, 0), new ScriptedTools(steps, failing, root), new Background(), new Tranche(), new ScriptedRuns(steps), root, CLOCK);
    }

    private final class Background implements BackgroundTools {

        @Override
        public Running start(String tool, List<String> arguments, Map<String, String> environment, OperationOutput output) {
            steps.add(String.join(" ", List.of("start", tool, String.join(" ", arguments.subList(1, arguments.size())))).strip());
            return () -> {
                steps.add("stop " + tool);
                return 0;
            };
        }
    }

    private final class Tranche implements Ingestion {

        @Override
        public BackgroundTools.Running submit(String operationalUrl, List<String> bookIds) {
            steps.add("ingest " + String.join(" ", bookIds) + " at " + operationalUrl);
            return () -> {
                steps.add("stop ingestion");
                return 0;
            };
        }
    }
}
