package org.ulpgc.tarantino.bench.trial;

import java.util.List;
import java.util.Optional;

/** What {@code bench ready} asks of a running deployment (SPEC §6.5, §6.8 and §12.2). */
interface ReadyCluster {

    /** The {@code index_version} of {@code GET /index/status}, or empty if it did not give one. */
    Optional<String> indexVersion();

    /** The alive workers of {@code GET /control/workers}, or none if it did not answer. */
    List<TrialWorker> workers();

    /** The {@code index_version} the worker's {@code GET /ready/query} answers with a {@code 200}, or empty if it is not ready. */
    Optional<String> readyOn(TrialWorker worker);

    /**
     * Whether the worker's {@code GET /internal/placement} reports {@code cluster_safe}: always in design {@code local},
     * where it has no {@code grid} part, and never when it did not answer.
     */
    boolean clusterSafe(TrialWorker worker);
}
