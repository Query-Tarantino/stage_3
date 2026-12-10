package org.ulpgc.tarantino.devops.deployment.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.deployment.model.Prerequisite;
import org.ulpgc.tarantino.devops.deployment.model.Requirements;
import org.ulpgc.tarantino.devops.deployment.ports.DockerCli;
import org.ulpgc.tarantino.devops.deployment.ports.HostFacts;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CheckPrerequisitesTest {

    private static final Requirements THREE_GIB_HEAP = Requirements.forWorkerHeap(3 * Requirements.GIB, 7071);

    @Test
    void reportsEveryPrerequisiteMetOnAComputerReadyToJoin() {
        List<Prerequisite> checked = check(docker(Optional.of("28.5.1")), host(16 * Requirements.GIB, 100 * Requirements.GIB), true);

        assertEquals(7, checked.size());
        assertEquals(List.of(), checked.stream().filter(prerequisite -> !prerequisite.met()).toList());
    }

    @Test
    void reportsADaemonThatDoesNotAnswerTooLittleMemoryAndAPeerPortHeldByAnotherProgram() {
        Map<String, Boolean> met = check(docker(Optional.empty()), host(8 * Requirements.GIB, 100 * Requirements.GIB), false).stream()
                .collect(Collectors.toMap(Prerequisite::name, Prerequisite::met));

        assertEquals(true, met.get(Prerequisite.DOCKER_CLIENT));
        assertEquals(false, met.get(Prerequisite.DOCKER_DAEMON));
        assertEquals(false, met.get(Prerequisite.MEMORY));
        assertEquals(false, met.get(Prerequisite.PEER_PORT));
        assertEquals(true, met.get(Prerequisite.DISK));
    }

    private static List<Prerequisite> check(DockerCli docker, HostFacts host, boolean peerListening) {
        return new CheckPrerequisites(docker, host, THREE_GIB_HEAP).check(peerListening);
    }

    private static DockerCli docker(Optional<String> server) {
        return new DockerCli() {
            @Override
            public Optional<String> clientVersion() {
                return Optional.of("28.5.1");
            }

            @Override
            public Optional<String> serverVersion() {
                return server;
            }

            @Override
            public Optional<String> composeVersion() {
                return Optional.of("2.40.3");
            }
        };
    }

    private static HostFacts host(long memory, long disk) {
        return new HostFacts() {
            @Override
            public long totalMemoryBytes() {
                return memory;
            }

            @Override
            public long freeDiskBytes() {
                return disk;
            }

            @Override
            public Optional<String> lanAddress() {
                return Optional.of("10.0.0.11");
            }
        };
    }
}
