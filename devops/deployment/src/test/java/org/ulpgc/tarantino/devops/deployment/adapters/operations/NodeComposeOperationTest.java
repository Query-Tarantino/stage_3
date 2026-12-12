package org.ulpgc.tarantino.devops.deployment.adapters.operations;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DockerMode;
import org.ulpgc.tarantino.devops.deployment.model.node.NodeAction;
import org.ulpgc.tarantino.devops.deployment.ports.NodeEngine;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NodeComposeOperationTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneOffset.UTC);

    private final List<String> lines = new ArrayList<>();
    private final List<List<String>> commands = new ArrayList<>();
    private final List<String> reports = new ArrayList<>();
    private Runnable reportSeatStopped = () -> reports.add("STOPPED");

    @Test
    void killsOneProcessAndSaysWhenAsTheChaosScriptsDid() {
        int exit = operation("deployment.process-kill", true, Optional.of("n2")).run(List.of("worker2"), output());

        assertEquals(0, exit);
        assertEquals(List.of("kill worker2 on n2 at 2026-12-10T10:00:00.000Z"), lines);
        assertEquals(List.of(List.of("kill", "-s", "SIGKILL", "worker2")), commands);
    }

    @Test
    void refusesAnUnknownProcessAndAComputerWithoutANodeButTearsNothingDownThere() {
        assertEquals(2, operation("deployment.process-start", true, Optional.of("n1")).run(List.of("nginx"), output()));
        assertEquals(2, operation("deployment.node-pause", false, Optional.empty()).run(List.of(), output()));
        assertEquals(0, operation("deployment.node-teardown", false, Optional.empty()).run(List.of(), output()));
        assertEquals(List.of(), commands);
    }

    @Test
    void reportsTheSeatStoppedOnlyAfterATeardownOfANode() {
        operation("deployment.node-teardown", true, Optional.of("n1")).run(List.of(), output());
        operation("deployment.node-teardown", false, Optional.of("n2")).run(List.of(), output());
        operation("deployment.node-teardown", false, Optional.empty()).run(List.of(), output());
        operation("deployment.node-stop", true, Optional.of("n1")).run(List.of(), output());

        assertEquals(List.of("STOPPED", "STOPPED"), reports);
    }

    @Test
    void aTeardownSucceedsEvenWhenTheRegistryCannotBeTold() {
        reportSeatStopped = () -> {
            throw new UncheckedIOException(new IOException("registry down"));
        };

        int exit = operation("deployment.node-teardown", true, Optional.of("n1")).run(List.of(), output());

        assertEquals(0, exit);
        assertEquals("The registry was not told this seat is STOPPED: java.io.IOException: registry down", lines.getLast());
    }

    private NodeComposeOperation operation(String name, boolean hasEnvironment, Optional<String> node) {
        NodeAction action = NodeAction.DEPLOYMENT.stream().filter(candidate -> candidate.name().equals(OperationName.parse(name))).findFirst().orElseThrow();
        return new NodeComposeOperation(action, engine(hasEnvironment), () -> node, CLOCK, reportSeatStopped);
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

    private NodeEngine engine(boolean hasEnvironment) {
        return new NodeEngine() {
            @Override
            public DockerMode mode() {
                return DockerMode.ENGINE;
            }

            @Override
            public void environment(Map<String, String> variables) {
            }

            @Override
            public boolean hasEnvironment() {
                return hasEnvironment;
            }

            @Override
            public List<String> images(Consumer<String> lines) {
                return List.of();
            }

            @Override
            public boolean present(String image) {
                return true;
            }

            @Override
            public int pull(String image, Consumer<String> lines) {
                return 0;
            }

            @Override
            public int compose(List<String> arguments, Consumer<String> lines) {
                commands.add(arguments);
                return 0;
            }
        };
    }
}
