package org.ulpgc.tarantino.bench.fault;

import java.time.Instant;

/**
 * Waits for the healthy baseline of a fault run (SPEC §8.4, step 1): every book of tranche 1 {@code PUBLISHED} and every
 * alive worker with the role {@code query} ready on the same index version.
 */
@FunctionalInterface
interface Baseline {

    /** Whether the baseline held before the phase timeout counted from {@code start}. */
    boolean reachedFrom(Instant start);
}
