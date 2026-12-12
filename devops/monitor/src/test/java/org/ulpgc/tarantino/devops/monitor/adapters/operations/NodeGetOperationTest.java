package org.ulpgc.tarantino.devops.monitor.adapters.operations;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DockerMode;
import org.ulpgc.tarantino.devops.deployment.ports.NodeEngine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NodeGetOperationTest {

    private final List<List<String>> composed = new ArrayList<>();

    @Test
    void getsFromInsideAProcessAndRefusesAnythingButAnHttpUrlOfAKnownProcess() {
        NodeGetOperation get = new NodeGetOperation(engine(), () -> Optional.of("n2"));

        assertEquals(0, get.run(List.of("worker", "http://localhost:7000/ready/query"), quiet()));
        assertEquals(List.of("exec", "-T", "worker", "curl", "-isS", "--max-time", "30", "http://localhost:7000/ready/query"), composed.getFirst());
        assertEquals(2, get.run(List.of("worker", "file:///etc/passwd"), quiet()));
        assertEquals(2, get.run(List.of("worker", "http://localhost:7000/x; rm -rf /"), quiet()));
        assertEquals(2, get.run(List.of("bash", "http://localhost:7000/health"), quiet()));
        assertEquals(2, new NodeGetOperation(engine(), Optional::empty).run(List.of("worker", "http://localhost:7000/health"), quiet()));
        assertEquals(1, composed.size());
    }

    private NodeEngine engine() {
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
                return true;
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
                composed.add(arguments);
                return 0;
            }
        };
    }

    private static OperationOutput quiet() {
        return new OperationOutput() {
            @Override
            public void line(String text) {
            }

            @Override
            public void run(String runId) {
            }
        };
    }
}
