package org.ulpgc.tarantino.devops.deployment.commands;

import org.ulpgc.tarantino.devops.deployment.model.Prerequisite;
import org.ulpgc.tarantino.devops.deployment.model.Requirements;
import org.ulpgc.tarantino.devops.deployment.ports.DockerCli;
import org.ulpgc.tarantino.devops.deployment.ports.HostFacts;

import java.util.List;
import java.util.Optional;

/** Checks what a computer needs before it joins a group, each prerequisite on its own (SPEC §14.1). */
public final class CheckPrerequisites {

    private final DockerCli docker;
    private final HostFacts host;
    private final Requirements requirements;

    public CheckPrerequisites(DockerCli docker, HostFacts host, Requirements requirements) {
        this.docker = docker;
        this.host = host;
        this.requirements = requirements;
    }

    /** {@code peerListening} says whether this service holds its peer port, which another program could take. */
    public List<Prerequisite> check(boolean peerListening) {
        long memory = host.totalMemoryBytes();
        long disk = host.freeDiskBytes();
        Optional<String> address = host.lanAddress();
        return List.of(
                present(Prerequisite.DOCKER_CLIENT, docker.clientVersion()),
                present(Prerequisite.DOCKER_DAEMON, docker.serverVersion()),
                present(Prerequisite.COMPOSE, docker.composeVersion()),
                new Prerequisite(Prerequisite.PEER_PORT, peerListening, String.valueOf(requirements.peerPort())),
                new Prerequisite(Prerequisite.MEMORY, memory >= requirements.memoryBytes(), String.valueOf(memory)),
                new Prerequisite(Prerequisite.DISK, disk >= requirements.diskBytes(), String.valueOf(disk)),
                present(Prerequisite.LAN_ADDRESS, address));
    }

    private static Prerequisite present(String name, Optional<String> value) {
        return new Prerequisite(name, value.isPresent(), value.orElse(null));
    }
}
