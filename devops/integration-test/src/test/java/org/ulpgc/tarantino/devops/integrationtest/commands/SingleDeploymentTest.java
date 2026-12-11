package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SingleDeploymentTest {

    @TempDir
    Path root;

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private final CollectedOutput output = new CollectedOutput();

    @Test
    void measuresInOneRunBetweenAFreshDeploymentAndTheCollectedLogs() throws Exception {
        int exit = runner(0).run(new Experiment(true), "grid", List.of("integration-test.sample", "grid"), output);

        assertEquals(0, exit);
        assertEquals(List.of("teardown", "deploy grid W4 {TARANTINO_CANDIDATES=none}", "open sample-grid", "measure", "collect", "after collect", "close", "after close"), steps);
        assertTrue(Files.readAllLines(root.resolve("benchmarks/runs").resolve(ScriptedRuns.RUN_ID).resolve("log.txt")).contains("H1: a hypothesis"));
    }

    @Test
    void opensNoRunWhenTheDeploymentFails() throws Exception {
        assertEquals(1, runner(1).run(new Experiment(true), "local", List.of(), output));

        assertEquals(List.of("teardown", "deploy local W4 {TARANTINO_CANDIDATES=none}"), steps);
        assertEquals("sample: the deployment failed, so nothing was measured", output.lines.getLast());
    }

    @Test
    void stillCollectsAndClosesTheRunWhenAStepFailsOrThrows() throws Exception {
        assertEquals(1, runner(0).run(new Experiment(false), "grid", List.of(), output));
        assertTrue(steps.containsAll(List.of("collect", "after collect", "close", "after close")), steps.toString());

        steps.clear();
        assertThrows(IllegalStateException.class, () -> runner(0).run(new Throwing(), "grid", List.of(), output));
        assertEquals(List.of("teardown", "deploy grid W4 {TARANTINO_CANDIDATES=none}", "open sample-grid", "collect", "close"), steps);
    }

    private SingleDeployment runner(int deployExit) {
        return new SingleDeployment(new ScriptedGroup(steps, deployExit), new ScriptedRuns(steps), root);
    }

    private class Experiment implements GroupExperiment {

        private final boolean measures;

        Experiment(boolean measures) {
            this.measures = measures;
        }

        @Override
        public String name() {
            return "sample";
        }

        @Override
        public DeploymentChoice choice(String design) {
            return new DeploymentChoice(design, "W4", Map.of("TARANTINO_CANDIDATES", "none"));
        }

        @Override
        public List<String> plan(String design) {
            return List.of("H1: a hypothesis");
        }

        @Override
        public boolean measure(ExperimentRun run) {
            steps.add("measure");
            return measures;
        }

        @Override
        public boolean afterCollect(ExperimentRun run) {
            steps.add("after collect");
            return true;
        }

        @Override
        public boolean afterClose(ExperimentRun run) {
            steps.add("after close");
            return true;
        }
    }

    private final class Throwing extends Experiment {

        Throwing() {
            super(true);
        }

        @Override
        public boolean measure(ExperimentRun run) {
            throw new IllegalStateException("MongoDB went away");
        }
    }
}
