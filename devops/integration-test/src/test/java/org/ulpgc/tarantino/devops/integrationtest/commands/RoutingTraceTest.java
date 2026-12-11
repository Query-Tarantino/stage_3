package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.ports.BackgroundTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.WorkerRoles;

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

class RoutingTraceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path root;

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private final CollectedOutput output = new CollectedOutput();

    @BeforeEach
    void corpus() throws IOException {
        Files.createDirectories(root.resolve("workload"));
        Files.write(root.resolve(WorkloadFiles.CORPUS_SHA), List.of("aa  1342.txt"));
    }

    @Test
    void tracesTheFiveCasesUnderLoadAndPutsTheRunOnOneTimelineOnceItIsClosed() throws Exception {
        int exit = run(Set.of(), true);

        assertEquals(0, exit);
        List<String> cases = steps.stream().filter(step -> step.startsWith("bench trace command") || step.startsWith("deployment.") || step.startsWith("assign")).toList();
        assertEquals(List.of("bench trace command join 1 true n4-w1 10.0.0.4:7000", "deployment.process-start n4 worker",
                "bench trace command leave 1 true n3-w1 10.0.0.3:7000", "deployment.process-kill n3 worker",
                "bench trace command recover 1 true n3-w1 10.0.0.3:7000", "deployment.process-start n3 worker",
                "bench trace command role_move 1 true n2-w1 10.0.0.2:7000", "assign n2-w1 [crawler, indexer]", "assign n2-w1 [crawler, indexer, query]",
                "bench trace command leave 1 false n4-w1 10.0.0.4:7000", "deployment.process-kill n4 worker"), cases);
        assertEquals(List.of("stop fault-load", "stop health", "collect", "close", "bench trace grid"), steps.subList(steps.size() - 5, steps.size()));
    }

    @Test
    void endsTheCasesAtTheFirstFailureButStillStopsTheLoadAndTracesTheRun() throws Exception {
        int exit = run(Set.of(), false);

        assertEquals(1, exit);
        assertTrue(steps.stream().noneMatch(step -> step.contains("command leave 1 false")), steps.toString());
        assertTrue(output.lines.contains("routing-trace: the roles of n2-w1 could not be changed"), output.lines.toString());
        assertEquals(List.of("stop fault-load", "stop health", "collect", "close", "bench trace grid"), steps.subList(steps.size() - 5, steps.size()));
    }

    private int run(Set<String> failing, boolean rolesTaken) throws InterruptedException {
        WorkerRoles roles = (worker, workerRoles) -> {
            steps.add("assign " + worker + " " + workerRoles);
            return rolesTaken;
        };
        RoutingTrace trace = new RoutingTrace(new ScriptedGroup(steps, 0), new ScriptedTools(steps, failing, root), new Background(), roles, root, CLOCK);
        return new SingleDeployment(new ScriptedGroup(steps, 0), new ScriptedRuns(steps), root).run(trace, "grid", List.of(), output);
    }

    private final class Background implements BackgroundTools {

        @Override
        public Running start(String tool, List<String> arguments, Map<String, String> environment, OperationOutput output) {
            steps.add("start " + tool);
            return () -> {
                steps.add("stop " + tool);
                return 0;
            };
        }
    }
}
