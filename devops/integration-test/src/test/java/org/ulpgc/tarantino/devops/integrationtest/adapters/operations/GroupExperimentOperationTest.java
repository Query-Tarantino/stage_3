package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.commands.ExperimentRun;
import org.ulpgc.tarantino.devops.integrationtest.commands.GroupExperiment;
import org.ulpgc.tarantino.devops.integrationtest.commands.SingleDeployment;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GroupExperimentOperationTest {

    private static final SingleDeployment PLAN_ONLY = new SingleDeployment(null, null, Path.of("."));

    private final List<String> lines = new ArrayList<>();

    @Test
    void printsThePlanOfTheDesignOnADryRunWithTheExperimentsArgument() throws Exception {
        int exit = courseClient().run(List.of("grid", "load-test.jar", "--dry-run"), output());

        assertEquals(0, exit);
        assertEquals(List.of("grid with load-test.jar"), lines);
    }

    @Test
    void refusesAnUnknownDesignAMissingArgumentAndARefusedExperiment() throws Exception {
        assertEquals(2, courseClient().run(List.of("mongo", "load-test.jar"), output()));
        assertEquals(2, courseClient().run(List.of("grid", "--dry-run"), output()));
        assertEquals("Usage: integration-test.course-client <local|grid> <path to load-test.jar> [--dry-run]: experiment course-client on the group", lines.getLast());
        assertEquals(1, courseClient().run(List.of("grid", "other.jar", "--dry-run"), output()));
        assertEquals("course-client: other.jar is not the course client", lines.getLast());
    }

    private static GroupExperimentOperation courseClient() {
        return new GroupExperimentOperation("course-client", List.of("path to load-test.jar"), arguments -> {
            if (!arguments.getFirst().equals("load-test.jar")) {
                throw new IllegalArgumentException(arguments.getFirst() + " is not the course client");
            }
            return new Planned(arguments.getFirst());
        }, PLAN_ONLY);
    }

    private OperationOutput output() {
        return new OperationOutput() {
            @Override
            public void line(String text) {
                lines.add(text);
            }

            @Override
            public void run(String runId) {
            }
        };
    }

    private record Planned(String jar) implements GroupExperiment {

        @Override
        public String name() {
            return "course-client";
        }

        @Override
        public DeploymentChoice choice(String design) {
            return new DeploymentChoice(design, "W4", Map.of());
        }

        @Override
        public List<String> plan(String design) {
            return List.of(design + " with " + jar);
        }

        @Override
        public boolean measure(ExperimentRun run) {
            throw new AssertionError("A dry run measures nothing");
        }
    }
}
