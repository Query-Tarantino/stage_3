package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** A node operation of SPEC §14.7 on some node seats of the group at once, as the chaos scripts ran theirs in parallel. */
final class FleetActions {

    private FleetActions() {
    }

    /** How many of those seats did not run it to a successful end, every seat counted when one is not in the group. */
    static int together(NodeFleet fleet, Group group, List<String> seats, OperationName operation, List<String> arguments, Consumer<String> lines)
            throws InterruptedException {
        List<Member> nodes = group.nodes().stream().filter(node -> seats.contains(node.seat().id())).toList();
        if (nodes.size() != seats.size()) {
            lines.accept("Not every one of " + String.join(" ", seats) + " is a node seat of the group");
            return seats.size();
        }
        try (ExecutorService together = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> exits = nodes.stream()
                    .map(node -> together.submit(() -> fleet.await(node, fleet.start(node, group.groupId(), operation, arguments), lines))).toList();
            int failed = 0;
            for (Future<Integer> exit : exits) {
                failed += succeeded(exit) ? 0 : 1;
            }
            return failed;
        }
    }

    private static boolean succeeded(Future<Integer> exit) throws InterruptedException {
        try {
            return exit.get() == 0;
        } catch (ExecutionException failure) {
            return false;
        }
    }
}
