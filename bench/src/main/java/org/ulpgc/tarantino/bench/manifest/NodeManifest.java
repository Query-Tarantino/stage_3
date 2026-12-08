package org.ulpgc.tarantino.bench.manifest;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.bench.network.SessionInventory;

import java.util.List;
import java.util.Map;

/**
 * A node of a lab run as {@code manifest.json} records it (SPEC §9): its name and address, its hardware and OS, its
 * Docker, the processes it runs with their JVM and {@code TARANTINO_*} variables and its link speed in Mb/s, all read
 * over SSH; its workers as
 * {@code GET /control/workers} lists them; and its clock offset at the start and at the end of the run, {@code null}
 * when no worker of the node was alive to ask.
 */
public record NodeManifest(String name, String address, HostInfo host, DockerState docker,
                           Map<String, ServiceConfiguration> processes, Integer linkSpeedMbps, List<JsonNode> workers,
                           ClockOffset clockOffsetAtStart, ClockOffset clockOffsetAtEnd) {

    static NodeManifest of(SessionInventory.Node node, String interfaceName, CommandRunner local, List<JsonNode> workers,
                           ClockOffset atStart) {
        CommandRunner remote = new SshCommandRunner(node.sshDestination(), local);
        return new NodeManifest(node.name(), node.address(), HostInfo.ofNode(remote), DockerState.of(remote),
                ServiceConfiguration.ofNodeContainers(remote), LinkSpeed.of(remote, interfaceName), workers, atStart, null);
    }

    NodeManifest withClockOffsetAtEnd(ClockOffset atEnd) {
        return new NodeManifest(name, address, host, docker, processes, linkSpeedMbps, workers, clockOffsetAtStart, atEnd);
    }
}
