package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.NodeJob;
import org.ulpgc.tarantino.devops.integrationtest.ports.Recording;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EndToEndTest {

    private static final String RUN_ID = "run-1";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path root;

    private final List<String> steps = new CopyOnWriteArrayList<>();

    @BeforeEach
    void tranche1() throws IOException {
        Files.createDirectories(root.resolve("workload"));
        Files.write(root.resolve("workload").resolve(EndToEnd.CANDIDATES), List.of("1342", "84", "", "11"));
        Files.createDirectories(root.resolve("benchmarks/runs").resolve(RUN_ID));
    }

    @Test
    void deploysTrancheOneAtW4ThenRunsEveryStepInsideTheRunAndCollectsItsLogs() throws Exception {
        int exit = endToEnd(Set.of(), 0);

        assertEquals(0, exit);
        assertEquals(List.of("teardown", "deploy grid W4 {TARANTINO_CANDIDATES=tranche1_ids.txt}", "open e2e-grid",
                "bench wait PUBLISHED 3 1800", "bench ready http://n1:8081 1800", "bench placement loaded",
                "checks equivalence --output", "bench integrity", "checks", "collect", "close"), steps);
        List<String> outcomes = outcomes();
        assertEquals(7, outcomes.size());
        assertTrue(outcomes.stream().allMatch(line -> line.startsWith("PASS  ")), outcomes.toString());
    }

    @Test
    void stopsAfterTrancheOneIsNotPublishedButStillCollectsAndClosesTheRun() throws Exception {
        int exit = endToEnd(Set.of("wait"), 0);

        assertEquals(1, exit);
        assertEquals(List.of("teardown", "deploy grid W4 {TARANTINO_CANDIDATES=tranche1_ids.txt}", "open e2e-grid",
                "bench wait PUBLISHED 3 1800", "collect", "close"), steps);
        assertTrue(outcomes().contains("FAIL  the 3 books of tranche 1 PUBLISHED"), outcomes().toString());
    }

    @Test
    void aFailedCheckDoesNotStopTheStepsAfterIt() throws Exception {
        int exit = endToEnd(Set.of("equivalence"), 0);

        assertEquals(1, exit);
        assertTrue(steps.containsAll(List.of("bench integrity", "checks")), steps.toString());
    }

    @Test
    void aFailedDeploymentRunsNoStepButKeepsTheRun() throws Exception {
        int exit = endToEnd(Set.of(), 1);

        assertEquals(1, exit);
        assertEquals(List.of("teardown", "deploy grid W4 {TARANTINO_CANDIDATES=tranche1_ids.txt}", "open e2e-grid", "collect", "close"), steps);
        assertEquals(List.of("FAIL  deploy grid at W4 with tranche 1, before the run opened, so its manifest records this deployment"), outcomes());
    }

    private int endToEnd(Set<String> failing, int deployExit) throws InterruptedException {
        EndToEnd endToEnd = new EndToEnd(new ScriptedGroup(deployExit), new ScriptedTools(failing), new RecordingRuns(), root, CLOCK);
        return endToEnd.run("grid", new OperationOutput() {
            @Override
            public void line(String text) {
            }

            @Override
            public void run(String runId) {
            }
        });
    }

    private List<String> outcomes() throws IOException {
        return Files.readAllLines(root.resolve("benchmarks/runs").resolve(RUN_ID).resolve("log.txt")).stream()
                .filter(line -> line.startsWith("PASS  ") || line.startsWith("FAIL  ")).toList();
    }

    private final class ScriptedGroup implements GroupDeployment {

        private final int deployExit;

        ScriptedGroup(int deployExit) {
            this.deployExit = deployExit;
        }

        @Override
        public int deploy(DeploymentChoice choice, OperationOutput output) {
            steps.add("deploy " + choice.design() + " " + choice.configuration() + " " + choice.variants());
            return deployExit;
        }

        @Override
        public int teardown(OperationOutput output) {
            steps.add("teardown");
            return 0;
        }

        @Override
        public Map<String, String> environment(DeploymentChoice choice) {
            return Map.of("TARANTINO_OPERATIONAL_URL", "http://n1:8081");
        }

        @Override
        public Map<String, String> environment() {
            throw new AssertionError("The end to end gives the tools its own deployment's environment");
        }

        @Override
        public Optional<String> nodeAddress(String seat) {
            throw new AssertionError("No node address here");
        }

        @Override
        public List<String> loadGateways() {
            throw new AssertionError("No search phase here");
        }

        @Override
        public int onNodes(List<String> seats, String operation, List<String> arguments, OperationOutput output) {
            throw new AssertionError("No node operation here");
        }

        @Override
        public NodeJob startOnNode(String seat, String operation, List<String> arguments, OperationOutput output) {
            throw new AssertionError("The end to end starts nothing on a node");
        }

        @Override
        public Recording record(Path runDirectory) {
            throw new AssertionError("The end to end records nothing");
        }

        @Override
        public int collect(Path runDirectory, Optional<String> trial, OperationOutput output) {
            steps.add("collect");
            return 0;
        }
    }

    private final class ScriptedTools implements BenchTools {

        private final Set<String> failing;

        ScriptedTools(Set<String> failing) {
            this.failing = failing;
        }

        @Override
        public int bench(List<String> arguments, Map<String, String> environment, OperationOutput output) {
            return step("bench", arguments);
        }

        @Override
        public int checks(List<String> arguments, Map<String, String> environment, OperationOutput output) {
            return step("checks", arguments);
        }

        private int step(String tool, List<String> arguments) {
            List<String> shown = arguments.stream().filter(argument -> !argument.contains(root.getFileName().toString())).toList();
            steps.add(String.join(" ", Stream.concat(Stream.of(tool), shown.stream()).toList()));
            return arguments.stream().anyMatch(failing::contains) ? 1 : 0;
        }
    }

    private final class RecordingRuns implements RunRecords {

        @Override
        public String open(Path runs, String experiment, List<String> command, Map<String, String> environment) {
            steps.add("open " + experiment);
            return RUN_ID;
        }

        @Override
        public void close(Path runDirectory, Map<String, String> environment) {
            steps.add("close");
        }
    }
}
