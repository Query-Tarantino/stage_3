package org.ulpgc.tarantino.bench.usage;

import java.time.Instant;

/**
 * A stretch of a run whose resource use is reported apart (SPEC §9): a phase of a trial of block {@code comparison}, or
 * a period of a fault run (SPEC §8.4). It holds the instants from its start up to, not including, its end.
 */
record UsageWindow(String label, Instant start, Instant end) {

    boolean contains(Instant instant) {
        return !instant.isBefore(start) && instant.isBefore(end);
    }
}
