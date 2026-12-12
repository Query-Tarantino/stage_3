package org.ulpgc.tarantino.bench.availability;

import org.ulpgc.tarantino.bench.fault.FaultRun;

import java.time.Instant;
import java.util.Locale;

/** The three periods of a fault run's load, by the instant the open loop planned each request (SPEC §8.4). */
public enum Period {

    BEFORE, DURING, AFTER;

    static Period of(Instant scheduledAt, FaultRun fault) {
        if (scheduledAt.isBefore(fault.failedAt())) {
            return BEFORE;
        }
        return scheduledAt.isBefore(fault.restoredAt()) ? DURING : AFTER;
    }

    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
