package org.ulpgc.tarantino.devops.deployment.model.roles;

import java.util.List;

/** A worker as {@code GET /control/workers} lists it (SPEC §6.5). */
public record ClusterWorker(String workerId, String node, String host, int port, boolean alive, List<String> rolesAssigned, List<String> rolesActive, long assignment) {

    public ClusterWorker {
        rolesAssigned = rolesAssigned == null ? List.of() : List.copyOf(rolesAssigned);
        rolesActive = rolesActive == null ? List.of() : List.copyOf(rolesActive);
    }
}
