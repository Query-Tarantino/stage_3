package org.ulpgc.tarantino.bench.manifest;

import org.ulpgc.tarantino.bench.network.SessionInventory;

import java.util.Map;

/**
 * A node of a lab run as {@code manifest.json} records it (SPEC §9): its name and address, its hardware and OS, its
 * Docker, and the processes it runs with their JVM and {@code TARANTINO_*} variables, all read over SSH.
 */
public record NodeManifest(String name, String address, HostInfo host, DockerState docker,
                           Map<String, ServiceConfiguration> processes) {

    public static NodeManifest of(SessionInventory.Node node, CommandRunner local) {
        CommandRunner remote = new SshCommandRunner(node.address(), local);
        return new NodeManifest(node.name(), node.address(), HostInfo.ofNode(remote), DockerState.of(remote),
                ServiceConfiguration.ofNodeContainers(remote));
    }
}
