package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.BlockSettings;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.ComparisonExperiment;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.ComparisonExperiments;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComparisonBlockTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC);
    private static final BlockSettings ONE_REPETITION = new BlockSettings(List.of(1), List.of(8, 32), "1800");
    private static final ComparisonExperiment GRID_AT_W4 = ComparisonExperiments.designComparison(List.of("grid"), List.of("W4"));

    @TempDir
    Path root;

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private final CollectedOutput output = new CollectedOutput();

    @BeforeEach
    void corpus() throws IOException {
        Files.createDirectories(root.resolve("workload"));
        Files.write(root.resolve(ComparisonBlock.CORPUS_SHA), List.of("aa  1342.txt", "bb  84.txt"));
    }

    @Test
    void runsStepsOneToSixOfATrialAroundItsRecordingAndThenTheRunsSummaries() throws Exception {
        int exit = block(Set.of(), 0).run(GRID_AT_W4, ONE_REPETITION, List.of("integration-test.design-comparison"), output);

        assertEquals(0, exit);
        assertEquals(List.of("open design-comparison", "teardown", "deploy grid W4 {TARANTINO_CANDIDATES=mirror}", "record",
                "bench placement empty design-grid-config-W4-rep-1", "bench wait PUBLISHED 2 1800", "bench ready http://n1:8081 1800",
                "bench placement loaded design-grid-config-W4-rep-1", "checks equivalence --output",
                "bench load http://n1:80,http://n2:80 8 design-grid-config-W4-rep-1-clients-8",
                "bench load http://n1:80,http://n2:80 32 design-grid-config-W4-rep-1-clients-32", "bench search-latency design-grid-config-W4-rep-1",
                "stop recording", "collect design-grid-config-W4-rep-1", "bench indexing design-grid-config-W4-rep-1",
                "bench copies design-grid-config-W4-rep-1", "bench usage design-grid-config-W4-rep-1", "bench manifest trial design-grid-config-W4-rep-1",
                "bench ingest-throughput", "bench coordination", "close"), steps);
    }

    @Test
    void deploysAVariantAndTimesNothingWithoutSearchPhases() throws Exception {
        int exit = block(Set.of(), 0).run(ComparisonExperiments.docReplicas(), ONE_REPETITION, List.of(), output);

        assertEquals(0, exit);
        assertTrue(steps.contains("deploy local W4 {TARANTINO_CANDIDATES=mirror, TARANTINO_DOCUMENT_REPLICAS=1}"), steps.toString());
        assertTrue(steps.stream().noneMatch(step -> step.startsWith("bench load") || step.startsWith("bench search-latency")), steps.toString());
    }

    @Test
    void timesNothingWhenEquivalenceFailsAndStillStopsTheRecording() throws Exception {
        int exit = block(Set.of("equivalence"), 0).run(GRID_AT_W4, ONE_REPETITION, List.of(), output);

        assertEquals(1, exit);
        assertTrue(steps.stream().noneMatch(step -> step.startsWith("bench load")), steps.toString());
        assertTrue(steps.indexOf("stop recording") < steps.indexOf("collect design-grid-config-W4-rep-1"), steps.toString());
        assertTrue(output.lines.contains("Trial design-grid-config-W4-rep-1: checks equivalence failed, so nothing is timed"), output.lines.toString());
        assertTrue(output.lines.contains("Done at 2026-12-11T10:00:00Z: 1 trials failed"), output.lines.toString());
    }

    @Test
    void aFailedDeploymentMeasuresNothingButCollectsAndRecordsTheTrial() throws Exception {
        int exit = block(Set.of(), 1).run(GRID_AT_W4, ONE_REPETITION, List.of(), output);

        assertEquals(1, exit);
        assertTrue(steps.containsAll(List.of("collect design-grid-config-W4-rep-1", "bench manifest trial design-grid-config-W4-rep-1")), steps.toString());
        assertTrue(steps.stream().noneMatch(step -> step.equals("record") || step.startsWith("bench indexing")), steps.toString());
        assertTrue(output.lines.stream().anyMatch(line -> line.startsWith("Step 6 at")), output.lines.toString());
    }

    @Test
    void plansTheHypothesesTheSearchPhasesAndEveryTrial() {
        List<String> plan = block(Set.of(), 0).plan(GRID_AT_W4, new BlockSettings(List.of(1, 2), List.of(8, 32), "1800"));

        assertEquals("Search phases: 8 32 clients, half on the gateway of n1 and half on that of n2", plan.get(plan.size() - 3));
        assertEquals(List.of("Trial 1: design-grid-config-W4-rep-1: design grid at W4", "Trial 2: design-grid-config-W4-rep-2: design grid at W4"),
                plan.subList(plan.size() - 2, plan.size()));
    }

    private ComparisonBlock block(Set<String> failing, int deployExit) {
        return new ComparisonBlock(new ScriptedGroup(steps, deployExit), new ScriptedTools(steps, failing, root), new ScriptedRuns(steps), root, CLOCK);
    }
}
