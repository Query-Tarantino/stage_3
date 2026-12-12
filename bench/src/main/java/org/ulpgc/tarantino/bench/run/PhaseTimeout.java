package org.ulpgc.tarantino.bench.run;

import java.time.Duration;
import java.util.Map;

/** {@code TARANTINO_PHASE_TIMEOUT_SECONDS} (SPEC §4.7): the longest wait for a phase before a run gives up. */
public final class PhaseTimeout {

    public static final String VARIABLE = "TARANTINO_PHASE_TIMEOUT_SECONDS";
    static final long DEFAULT_SECONDS = 1800;

    private PhaseTimeout() {
    }

    public static Duration from(Map<String, String> environment) {
        return Duration.ofSeconds(environment.containsKey(VARIABLE) ? Long.parseLong(environment.get(VARIABLE)) : DEFAULT_SECONDS);
    }
}
