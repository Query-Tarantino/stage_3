package org.ulpgc.tarantino.query.model;

import java.util.List;

/** Response payload of {@code GET /ready/query} (SPEC §6.8 and §12.2). */
public record ReadinessStatus(
        boolean ready,
        String workerId,
        String node,
        String design,
        Integer generation,
        String indexVersion,
        int books,
        long lagSeconds,
        List<String> reasons) {

    public static final String ROLE_NOT_ACTIVE = "role_not_active";
    public static final String LOADING = "loading";
    public static final String LAGGING = "lagging";
    public static final String GRID_NOT_JOINED = "grid_not_joined";
    public static final String GRID_DEGRADED = "grid_degraded";

    public ReadinessStatus {
        reasons = List.copyOf(reasons);
    }
}
