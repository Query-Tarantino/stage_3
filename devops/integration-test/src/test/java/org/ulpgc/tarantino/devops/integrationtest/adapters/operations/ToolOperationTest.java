package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.NodeJob;
import org.ulpgc.tarantino.devops.integrationtest.ports.Recording;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ToolOperationTest {

    private static final Map<String, String> LAST_DEPLOYMENT = Map.of("TARANTINO_PUBLIC_URL", "http://10.0.0.1:80");

    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<String> lines = new CopyOnWriteArrayList<>();

    @Test
    void runsTheBenchToolWithTheLastDeploymentsEnvironment() throws Exception {
        int exit = ToolOperation.bench(new RecordingTools(), new LastDeployment()).run(List.of("wait", "PUBLISHED", "40"), output());

        assertEquals(0, exit);
        assertEquals(List.of("bench [wait, PUBLISHED, 40] " + LAST_DEPLOYMENT), calls);
    }

    @Test
    void runsTheChecksWithoutArguments() throws Exception {
        int exit = ToolOperation.checks(new RecordingTools(), new LastDeployment()).run(List.of(), output());

        assertEquals(0, exit);
        assertEquals(List.of("checks [] " + LAST_DEPLOYMENT), calls);
    }

    @Test
    void refusesBenchWithoutATool() throws Exception {
        int exit = ToolOperation.bench(new RecordingTools(), new LastDeployment()).run(List.of(), output());

        assertEquals(2, exit);
        assertEquals(List.of(), calls);
        assertEquals("Usage: integration-test.bench <tool> [<argument>…]: one bench tool against the group's deployment", lines.getFirst());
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

    private final class RecordingTools implements BenchTools {

        @Override
        public int bench(List<String> arguments, Map<String, String> environment, OperationOutput output) {
            calls.add("bench " + arguments + " " + environment);
            return 0;
        }

        @Override
        public int checks(List<String> arguments, Map<String, String> environment, OperationOutput output) {
            calls.add("checks " + arguments + " " + environment);
            return 0;
        }
    }

    private static final class LastDeployment implements GroupDeployment {

        @Override
        public int deploy(DeploymentChoice choice, OperationOutput output) {
            throw new AssertionError("A tool never deploys");
        }

        @Override
        public int teardown(OperationOutput output) {
            throw new AssertionError("A tool never tears down");
        }

        @Override
        public Map<String, String> environment(DeploymentChoice choice) {
            throw new AssertionError("A tool reads the last deployment's environment");
        }

        @Override
        public Map<String, String> environment() {
            return LAST_DEPLOYMENT;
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
            throw new AssertionError("A tool starts nothing on a node");
        }

        @Override
        public Recording record(Path runDirectory) {
            throw new AssertionError("A tool records nothing");
        }

        @Override
        public int collect(Path runDirectory, Optional<String> trial, OperationOutput output) {
            throw new AssertionError("A tool never collects");
        }
    }
}
