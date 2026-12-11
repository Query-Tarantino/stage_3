package org.ulpgc.tarantino.bench.manifest;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.bench.network.LabNodes;
import org.ulpgc.tarantino.bench.network.SessionInventory;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A node of a lab run as {@code manifest.json} records it (SPEC §9): its name and address, its hardware and OS, its
 * Docker, the processes it runs with their JVM and {@code TARANTINO_*} variables and its link speed in Mb/s, all read
 * through its desktop service's {@code deployment.node-facts} or, from a clone, over SSH; its workers as
 * {@code GET /control/workers} lists them; and its clock offset at the start and at the end of the run, {@code null}
 * when no worker of the node was alive to ask.
 */
public record NodeManifest(String name, String address, HostInfo host, DockerState docker,
                           Map<String, ServiceConfiguration> processes, Integer linkSpeedMbps, List<JsonNode> workers,
                           ClockOffset clockOffsetAtStart, ClockOffset clockOffsetAtEnd) {

    static NodeManifest of(SessionInventory.Node node, String interfaceName, CommandRunner local, List<JsonNode> workers,
                           ClockOffset atStart) {
        Optional<LabNodes> labNodes = LabNodes.bound();
        if (labNodes.isPresent()) {
            return ofFacts(node, DockerState.tree(labNodes.get().facts(node.name())), workers, atStart);
        }
        CommandRunner remote = new SshCommandRunner(node.sshDestination(), local);
        return new NodeManifest(node.name(), node.address(), HostInfo.ofNode(remote), DockerState.of(remote),
                ServiceConfiguration.ofNodeContainers(remote), LinkSpeed.of(remote, interfaceName), workers, atStart, null);
    }

    /** From the JSON object of {@code deployment.node-facts} (SPEC §14.7). */
    static NodeManifest ofFacts(SessionInventory.Node node, JsonNode facts, List<JsonNode> workers, ClockOffset atStart) {
        HostInfo host = new HostInfo(facts.path("cpu").asText(), facts.path("cores").asInt(), facts.path("memory_bytes").asLong(),
                facts.path("disk_bytes").asLong(), facts.path("free_disk_bytes").asLong(), facts.path("operating_system").asText());
        Integer linkSpeed = facts.path("link_speed_mbps").isInt() ? facts.path("link_speed_mbps").asInt() : null;
        return new NodeManifest(node.name(), node.address(), host, DockerState.ofInfo(facts.path("docker_info")),
                ServiceConfiguration.ofInspected(facts.path("containers")), linkSpeed, workers, atStart, null);
    }

    NodeManifest withClockOffsetAtEnd(ClockOffset atEnd) {
        return new NodeManifest(name, address, host, docker, processes, linkSpeedMbps, workers, clockOffsetAtStart, atEnd);
    }
}
