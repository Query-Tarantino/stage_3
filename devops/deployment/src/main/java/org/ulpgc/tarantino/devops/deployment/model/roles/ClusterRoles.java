package org.ulpgc.tarantino.devops.deployment.model.roles;

import java.util.List;

/**
 * What step 3 shows, read from what runs: the leader of {@code GET /control/status}, the primary MongoDB reports,
 * every worker with its roles, and the roles no alive worker has active (SPEC §14.3).
 */
public record ClusterRoles(String design, String leader, String primary, List<ClusterWorker> workers, List<String> needed) {

    public static final List<String> ROLES = List.of("crawler", "indexer", "query");

    public ClusterRoles {
        workers = List.copyOf(workers);
        needed = List.copyOf(needed);
    }

    public static ClusterRoles of(String design, String leader, String primary, List<ClusterWorker> workers) {
        List<String> needed = ROLES.stream().filter(role -> workers.stream().noneMatch(worker -> worker.alive() && worker.rolesActive().contains(role))).toList();
        return new ClusterRoles(design, leader, primary, workers, needed);
    }
}
