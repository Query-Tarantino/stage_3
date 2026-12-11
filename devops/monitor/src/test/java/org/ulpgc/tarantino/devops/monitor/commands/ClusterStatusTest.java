package org.ulpgc.tarantino.devops.monitor.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClusterStatusTest {

    private final List<String> printed = new ArrayList<>();

    @Test
    void printsEachNodeAndTheMembersFromTheFirstNodeThatAnswers() throws InterruptedException {
        Map<String, List<String>> answers = Map.of(
                "n1 monitor.node-processes", List.of("worker\tUp 2 minutes (healthy)", "mongo\tUp 3 minutes"),
                "n2 monitor.node-processes", List.of("worker\tUp 2 minutes"),
                "n2 monitor.node-logs worker", List.of("Members {size:1", "Member [10.0.0.2]:5701 this", "]", "Members {size:2",
                        "Member [10.0.0.1]:5701", "Member [10.0.0.2]:5701 this", "]", "Started"),
                "n1 monitor.replica-set", List.of("10.0.0.1:27017 PRIMARY", "10.0.0.2:27017 SECONDARY"),
                "n2 monitor.consul-members", List.of("Node  Address  Status", "n1  10.0.0.1:8301  alive"),
                "n2 monitor.control-workers", List.of("{\"workers\": [{\"worker_id\": \"n1-w1\", \"node\": \"n1\", \"alive\": true,",
                        "\"roles_active\": [\"crawler\", \"query\"]}]}"));

        new ClusterStatus(fleet(answers)).print(new Group("group-a", "A", 1, "operator", "local",
                List.of(member("n1", Seat.N1), member("n2", Seat.N2))), output());

        assertEquals(List.of("== n1 (10.0.0.1)", "  worker\tUp 2 minutes (healthy)", "  mongo\tUp 3 minutes", "== n2 (10.0.0.2)", "  worker\tUp 2 minutes",
                "== Hazelcast", "  Members {size:2", "  Member [10.0.0.1]:5701", "  Member [10.0.0.2]:5701 this", "  ]",
                "== MongoDB replica set", "  10.0.0.1:27017 PRIMARY", "  10.0.0.2:27017 SECONDARY",
                "== Consul", "  Node  Address  Status", "  n1  10.0.0.1:8301  alive",
                "== Workers", "  n1-w1 on n1, alive true, roles crawler,query"), printed);
    }

    private static NodeFleet fleet(Map<String, List<String>> answers) {
        return new NodeFleet() {
            @Override
            public String start(Member node, String groupId, OperationName operation, List<String> arguments) {
                return node.seat().id() + " " + operation + (arguments.isEmpty() ? "" : " " + String.join(" ", arguments));
            }

            @Override
            public int await(Member node, String jobId, Consumer<String> lines) {
                answers.getOrDefault(jobId, List.of()).forEach(lines);
                return answers.containsKey(jobId) ? 0 : 1;
            }

            @Override
            public void stop(Member node, String jobId) {
                throw new AssertionError("The status stops no job");
            }
        };
    }

    private static Member member(String hostname, Seat seat) {
        return new Member(hostname, hostname, "10.0.0." + (seat.ordinal() + 1 - Seat.N1.ordinal()), Instant.EPOCH, seat, SeatState.RUNNING, List.of());
    }

    private OperationOutput output() {
        return new OperationOutput() {
            @Override
            public void line(String text) {
                printed.add(text);
            }

            @Override
            public void run(String runId) {
            }
        };
    }
}
