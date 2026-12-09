package org.ulpgc.tarantino.bench.copies;

/**
 * What one worker's {@code GET /internal/placement} said before the trial had data and once its index was loaded, saved
 * by {@code bench placement} as {@code placement/<trial>/<worker>-empty.json} and {@code -loaded.json} (SPEC §6.8 and §9).
 * {@code backupCostMb} is 0 in design {@code local}, which has no {@code grid} part.
 */
record WorkerPlacement(String workerId, String node, double emptyHeapMb, double loadedHeapMb, double backupCostMb,
                       long documentBytes) {

    /** {@code index_memory}: the heap the index added to this worker, as owner or as a local copy, without its backups. */
    double indexMemoryMb() {
        return loadedHeapMb - emptyHeapMb - backupCostMb;
    }
}
