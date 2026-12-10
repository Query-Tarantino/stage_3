package org.ulpgc.tarantino.devops.deployment.commands;

import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterRoles;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterWorker;
import org.ulpgc.tarantino.devops.deployment.ports.ControlClient;

import java.util.List;
import java.util.Optional;

/**
 * Step 3: the roles of the group's workers, read through its gateways, and the roles of this computer's workers,
 * changed with {@code PUT /control/workers/{worker_id}/roles} (SPEC §6.5 and §14.3).
 */
public final class GroupRoles {

    private final Enrollment enrollment;
    private final ControlClient control;

    public GroupRoles(Enrollment enrollment, ControlClient control) {
        this.enrollment = enrollment;
        this.control = control;
    }

    public ClusterRoles current() {
        Group group = group();
        return control.roles(addresses(group, List.of(Seat.N1, Seat.N2)), PlanDeployment.mongoUri(addresses(group, Seat.QUORUM)));
    }

    /** The roles this computer's workers have active, read without asking MongoDB. */
    public Optional<List<String>> activeHere() {
        return node().map(node -> control.workers(addresses(group(), List.of(Seat.N1, Seat.N2))).stream()
                .filter(worker -> worker.node().equals(node)).flatMap(worker -> worker.rolesActive().stream()).distinct().sorted().toList());
    }

    /** This computer's node, {@code n1} to {@code n4}, when it holds a node seat. */
    public Optional<String> node() {
        return enrollment.membership().flatMap(membership -> membership.copy().member(enrollment.machine().machineId()))
                .map(Member::seat).filter(Seat::node).map(Seat::id);
    }

    public ClusterWorker assign(String workerId, List<String> roles) {
        String node = node().orElseThrow(() -> new IllegalArgumentException("This computer runs no worker"));
        if (!workerId.startsWith(node + "-w")) {
            throw new IllegalArgumentException(workerId + " is not a worker of " + node);
        }
        if (!ClusterRoles.ROLES.containsAll(roles) || roles.stream().distinct().count() != roles.size()) {
            throw new IllegalArgumentException("Roles are crawler, indexer and query, each at most once: " + roles);
        }
        return control.assign(addresses(group(), List.of(Seat.N1, Seat.N2)), workerId, roles);
    }

    private Group group() {
        return enrollment.membership().orElseThrow(() -> new IllegalStateException("This computer has no group yet")).copy();
    }

    private static List<String> addresses(Group group, List<Seat> seats) {
        return seats.stream().map(group::holder).flatMap(Optional::stream).map(Member::address).toList();
    }
}
