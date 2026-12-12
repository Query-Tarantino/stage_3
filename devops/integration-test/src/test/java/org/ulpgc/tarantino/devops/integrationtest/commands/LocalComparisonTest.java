package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.ports.CorpusMirror;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.BlockSettings;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.LocalComparisonPlan;
import org.ulpgc.tarantino.devops.integrationtest.ports.BackgroundTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.LocalStack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalComparisonTest {

    private static final Map<String, String> ONE_TRIAL = Map.of("TARANTINO_REPETITIONS", "1", "TARANTINO_DESIGNS", "grid",
            "TARANTINO_LOCAL_PROCESSES", "2", "TARANTINO_CLIENTS_LIST", "8");

    @TempDir
    Path root;

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private final CollectedOutput output = new CollectedOutput();
    private final ScriptedStack stack = new ScriptedStack();
    private List<String> mirrorProblems = List.of();

    @BeforeEach
    void corpus() throws IOException {
        Files.createDirectories(root.resolve("workload"));
        Files.write(root.resolve(WorkloadFiles.CORPUS_SHA), List.of("aa  1342.txt", "bb  84.txt"));
    }

    @Test
    void runsEachTrialOnAFreshStackWithBenchAndChecksInsideItAndStatsOnThisComputer() throws Exception {
        int exit = comparison().run(plan(ONE_TRIAL), false, List.of(), ONE_TRIAL, output);

        assertEquals(0, exit);
        String run = "benchmarks/runs/" + ScriptedRuns.RUN_ID;
        String trial = "design-grid-config-P2-rep-1";
        assertEquals(List.of("build", "open local-comparison", "start stats", "fresh grid 2", "bench wait PUBLISHED 2 1800",
                "bench ready http://gateway:8081 1800", "checks equivalence workload/expected/corpus-queries.json --output " + run + "/equivalence/" + trial + ".json",
                "bench load http://gateway " + run + " 8 " + trial + "-clients-8", "bench search-latency " + run + " " + trial,
                "logs worker", "logs control", "logs gateway", "bench indexing " + run + " " + trial, "bench manifest trial " + trial, "stop stats",
                "bench usage " + run + " " + trial, "close", "remove"), steps);
    }

    @Test
    void stopsATrialWhoseEquivalenceFailsAndStillRecordsIt() throws Exception {
        stack.failing = "checks";

        assertEquals(1, comparison().run(plan(ONE_TRIAL), false, List.of(), ONE_TRIAL, output));

        assertTrue(steps.stream().noneMatch(step -> step.startsWith("bench load")), steps.toString());
        assertTrue(steps.containsAll(List.of("bench indexing benchmarks/runs/run-1 design-grid-config-P2-rep-1", "bench manifest trial design-grid-config-P2-rep-1", "close")), steps.toString());
    }

    @Test
    void refusesFromAPackageWithOtherContainersOrABadMirrorAndPlansWithoutTouchingDocker() throws Exception {
        stack.source = false;
        assertEquals(1, comparison().run(plan(ONE_TRIAL), false, List.of(), ONE_TRIAL, output));
        stack.source = true;
        stack.others = List.of("tarantino-a-worker-1");
        assertEquals(1, comparison().run(plan(ONE_TRIAL), false, List.of(), ONE_TRIAL, output));
        stack.others = List.of();
        mirrorProblems = List.of("84.txt differs");
        assertEquals(1, comparison().run(plan(ONE_TRIAL), false, List.of(), ONE_TRIAL, output));
        assertTrue(steps.isEmpty(), steps.toString());

        assertEquals(0, comparison().run(plan(Map.of()), true, List.of(), Map.of(), output));
        assertEquals("Trial design-grid-config-P4-rep-3: design grid with 4 worker processes on this computer", output.lines.getLast());
        assertTrue(steps.isEmpty(), steps.toString());
    }

    private LocalComparison comparison() {
        CorpusMirror mirror = new CorpusMirror() {
            @Override
            public List<String> problems() {
                return mirrorProblems;
            }

            @Override
            public int fill(Consumer<String> lines) {
                throw new AssertionError("local-comparison only checks the mirror");
            }
        };
        BackgroundTools background = (tool, arguments, environment, log) -> {
            steps.add("start " + tool);
            return () -> {
                steps.add("stop " + tool);
                return 0;
            };
        };
        return new LocalComparison(stack, mirror, new ScriptedTools(steps, Set.of(), root), background, new ScriptedRuns(steps), root);
    }

    private static LocalComparisonPlan plan(Map<String, String> environment) {
        return LocalComparisonPlan.of(environment, BlockSettings.of(environment, Optional.empty()));
    }

    private final class ScriptedStack implements LocalStack {

        boolean source = true;
        List<String> others = List.of();
        String failing = "";

        @Override
        public boolean fromSource() {
            return source;
        }

        @Override
        public List<String> otherContainers() {
            return others;
        }

        @Override
        public int build(OperationOutput output) {
            steps.add("build");
            return 0;
        }

        @Override
        public int freshStart(String design, int workerProcesses, OperationOutput output) {
            steps.add("fresh " + design + " " + workerProcesses);
            return 0;
        }

        @Override
        public int bench(List<String> arguments, OperationOutput output) {
            return step("bench", arguments);
        }

        @Override
        public int checks(List<String> arguments, OperationOutput output) {
            return step("checks", arguments);
        }

        @Override
        public void logs(String service, Path file) {
            steps.add("logs " + service);
        }

        @Override
        public void remove() {
            steps.add("remove");
        }

        private int step(String tool, List<String> arguments) {
            List<String> shown = new ArrayList<>(List.of(tool));
            shown.addAll(arguments);
            steps.add(String.join(" ", shown));
            return tool.equals(failing) ? 1 : 0;
        }
    }
}
