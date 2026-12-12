package org.ulpgc.tarantino.devops.monitor.commands;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;
import org.ulpgc.tarantino.devops.monitor.NodeLogs;
import org.ulpgc.tarantino.devops.monitor.NodeStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * The picture of which instance runs on which host, as {@code cluster/status.sh} printed it (SPEC §2.4): every node's
 * processes, the last Hazelcast member list a worker logged, the replica set, the Consul members and the worker
 * registry, each from the first node that answers.
 */
public final class ClusterStatus {

    private static final String UNREACHABLE = "  no answer";
    private static final String MEMBERS_START = "Members {size";
    private static final String MEMBERS_END = "]";
    private static final int SERVER_COUNT = 3;
    private static final int SUCCEEDED = 0;

    private final NodeFleet fleet;

    public ClusterStatus(NodeFleet fleet) {
        this.fleet = fleet;
    }

    public void print(Group group, OperationOutput output) throws InterruptedException {
        List<Member> nodes = group.nodes();
        for (Member node : nodes) {
            output.line("== " + node.seat().id() + " (" + node.address() + ")");
            indented(read(group, node, NodeStatus.PROCESSES.name(), List.of()), output);
        }
        output.line("== Hazelcast");
        indented(firstAnswer(group, nodes, NodeLogs.ACTION.name(), List.of("worker")).map(ClusterStatus::lastMemberList), output);
        output.line("== MongoDB replica set");
        indented(firstAnswer(group, servers(nodes), NodeStatus.REPLICA_SET.name(), List.of()), output);
        output.line("== Consul");
        indented(firstAnswer(group, nodes, NodeStatus.CONSUL_MEMBERS.name(), List.of()), output);
        output.line("== Workers");
        indented(firstAnswer(group, servers(nodes), NodeStatus.CONTROL_WORKERS.name(), List.of()).map(ClusterStatus::workers), output);
    }

    private static List<Member> servers(List<Member> nodes) {
        return nodes.stream().limit(SERVER_COUNT).toList();
    }

    private Optional<List<String>> firstAnswer(Group group, List<Member> nodes, OperationName operation, List<String> arguments) throws InterruptedException {
        for (Member node : nodes) {
            Optional<List<String>> answer = read(group, node, operation, arguments).filter(lines -> !lines.isEmpty());
            if (answer.isPresent()) {
                return answer;
            }
        }
        return Optional.empty();
    }

    private Optional<List<String>> read(Group group, Member node, OperationName operation, List<String> arguments) throws InterruptedException {
        List<String> lines = new ArrayList<>();
        try {
            return fleet.await(node, fleet.start(node, group.groupId(), operation, arguments), lines::add) == SUCCEEDED ? Optional.of(lines) : Optional.empty();
        } catch (RuntimeException unreachable) {
            return Optional.empty();
        }
    }

    static List<String> lastMemberList(List<String> logLines) {
        List<String> last = List.of();
        List<String> block = null;
        for (String line : logLines) {
            if (line.contains(MEMBERS_START)) {
                block = new ArrayList<>();
            }
            if (block != null) {
                block.add(line.strip());
                if (line.strip().equals(MEMBERS_END)) {
                    last = block;
                    block = null;
                }
            }
        }
        return last;
    }

    static List<String> workers(List<String> answer) {
        JsonNode registry = TarantinoJson.read(String.join("\n", answer), JsonNode.class);
        return StreamSupport.stream(registry.path("workers").spliterator(), false).map(worker -> worker.path("worker_id").asText() + " on " + worker.path("node").asText()
                + ", alive " + worker.path("alive").asBoolean() + ", roles " + StreamSupport.stream(worker.path("roles_active").spliterator(), false)
                .map(JsonNode::asText).collect(Collectors.joining(","))).toList();
    }

    private static void indented(Optional<List<String>> lines, OperationOutput output) {
        lines.ifPresentOrElse(answer -> answer.forEach(line -> output.line("  " + line)), () -> output.line(UNREACHABLE));
    }
}
