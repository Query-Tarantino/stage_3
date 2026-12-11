package org.ulpgc.tarantino.devops.integrationtest.model.session;

import org.ulpgc.tarantino.devops.deployment.model.Requirements;

import java.util.ArrayList;
import java.util.List;

/**
 * The checks of {@code session.sh start} on the nodes of a session (SPEC §2.4): each the same as {@code n1}, in CPU
 * model, cores, RAM and Docker mode, with the RAM and free disk of {@link Requirements}, and an interface on the LAN.
 */
public final class SessionChecks {

    private SessionChecks() {
    }

    public static List<String> problems(List<NodeDescription> nodes, Requirements requirements) {
        NodeDescription first = nodes.getFirst();
        List<String> problems = new ArrayList<>();
        for (NodeDescription node : nodes) {
            problems.addAll(problems(node, first, requirements));
        }
        return problems;
    }

    private static List<String> problems(NodeDescription node, NodeDescription first, Requirements requirements) {
        List<String> problems = new ArrayList<>();
        String seat = node.seat();
        if (node.rootless() != first.rootless()) {
            problems.add(seat + " and " + first.seat() + " do not both run rootless Docker");
        }
        if (!node.cpu().equals(first.cpu())) {
            problems.add(seat + " has another CPU than " + first.seat() + ": " + node.cpu());
        }
        if (node.cores() != first.cores()) {
            problems.add(seat + " has " + node.cores() + " cores and " + first.seat() + " " + first.cores());
        }
        if (gib(node.memoryBytes()) != gib(first.memoryBytes())) {
            problems.add(seat + " has " + gib(node.memoryBytes()) + " GiB of RAM and " + first.seat() + " " + gib(first.memoryBytes()));
        }
        if (node.memoryBytes() < requirements.memoryBytes()) {
            problems.add(seat + " has " + gib(node.memoryBytes()) + " GiB of RAM, below " + Requirements.WORKER_HEAPS_PER_NODE + " times TARANTINO_WORKER_HEAP");
        }
        if (node.freeDiskBytes() < requirements.diskBytes()) {
            problems.add(seat + " has " + gib(node.freeDiskBytes()) + " GiB free for Docker, below " + gib(requirements.diskBytes()));
        }
        if (node.lanInterface().isEmpty()) {
            problems.add(seat + " has no interface with its LAN address");
        }
        return problems;
    }

    private static long gib(long bytes) {
        return Math.round((double) bytes / Requirements.GIB);
    }
}
