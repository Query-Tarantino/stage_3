package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.adapters.SystemProcessRunner;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DockerCourseClientTest {

    private final List<String> commands = new ArrayList<>();
    private final List<String> lines = new ArrayList<>();

    @Test
    void runsTheJarWithTheBenchImageOfTheCommitStopsItAtItsLimitAndCountsThatAsDone() {
        ProcessRunner neverEnds = scripted(SystemProcessRunner.TIMED_OUT);

        int exit = new DockerCourseClient(neverEnds, () -> "abc123", Path.of(".")).run(Path.of("load-test.jar"), "http://n1:80", lines::add);

        assertEquals(0, exit);
        assertEquals("docker rm --force course-client", commands.getFirst());
        assertTrue(commands.get(1).endsWith("--entrypoint java querytarantino/tarantino-bench:abc123 -jar /course-client/load-test.jar http://n1:80"), commands.get(1));
        assertEquals(List.of("docker stop --time 30 course-client", "docker rm --force course-client"), commands.subList(2, 4));
        assertEquals("course-client: the client never ends, so it was stopped at 900 s, after its ramp", lines.getLast());
    }

    @Test
    void givesTheClientsOwnFailure() {
        assertEquals(1, new DockerCourseClient(scripted(1), () -> "abc123", Path.of(".")).run(Path.of("load-test.jar"), "http://n1:80", lines::add));
    }

    @Test
    void saysWhichBenchImageThisMachineLacks() {
        assertEquals(Optional.of("querytarantino/tarantino-bench:abc123"), new DockerCourseClient(inspecting(1), () -> "abc123", Path.of(".")).missingImage());
        assertEquals(Optional.empty(), new DockerCourseClient(inspecting(0), () -> "abc123", Path.of(".")).missingImage());
        assertEquals("docker image inspect querytarantino/tarantino-bench:abc123", commands.getLast());
    }

    private ProcessRunner inspecting(int inspectExit) {
        return (command, directory, environment, timeout, output) -> {
            commands.add(String.join(" ", command));
            return inspectExit;
        };
    }

    private ProcessRunner scripted(int clientExit) {
        return new ProcessRunner() {
            @Override
            public int run(List<String> command, Path directory, Map<String, String> environment, Duration timeout, Consumer<String> output) {
                commands.add(String.join(" ", command));
                return command.contains("run") ? clientExit : 0;
            }
        };
    }
}
