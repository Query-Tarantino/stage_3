package org.ulpgc.tarantino.bench.usage;

import java.time.Instant;

/**
 * A stretch of a run whose resource use is reported apart (SPEC §9), with the label it adds to the configuration in
 * {@code summary.csv}: a phase of a trial of block {@code comparison}, as {@code phase=ingestion-indexing} or
 * {@code clients=16}, or a period of a fault run (SPEC §8.4), as {@code period=during}. It holds the instants from its
 * start up to, not including, its end.
 */
record UsageWindow(String label, Instant start, Instant end) {

    boolean contains(Instant instant) {
        return !instant.isBefore(start) && instant.isBefore(end);
    }
}
