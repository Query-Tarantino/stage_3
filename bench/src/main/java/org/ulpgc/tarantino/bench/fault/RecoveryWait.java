package org.ulpgc.tarantino.bench.fault;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Polls the declared recovery condition of a fault run every second (SPEC §8.4, step 6): its instant is the first poll
 * at which every part holds. A part that cannot be read, because a route or MongoDB does not answer, does not hold.
 */
final class RecoveryWait {

    static final Duration POLL = Duration.ofSeconds(1);

    private static final Logger LOGGER = LoggerFactory.getLogger(RecoveryWait.class);

    private final Map<String, RecoveryCondition> conditions;
    private final Clock clock;
    private final Sleeper sleeper;

    RecoveryWait(Map<String, RecoveryCondition> conditions, Clock clock, Sleeper sleeper) {
        this.conditions = conditions;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    /** The first instant every part holds, or empty once {@code deadline} passes, after saying which did not. */
    Optional<Instant> until(Instant deadline) {
        try {
            for (Instant now = clock.instant(); ; now = clock.instant()) {
                Map<String, String> unmet = unmetAt(now);
                if (unmet.isEmpty()) {
                    return Optional.of(now);
                }
                if (!now.isBefore(deadline)) {
                    LOGGER.error("The recovery condition did not hold by {}: {}", deadline, unmet);
                    return Optional.empty();
                }
                sleeper.sleep(POLL);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private Map<String, String> unmetAt(Instant now) {
        Map<String, String> unmet = new LinkedHashMap<>();
        conditions.forEach((name, condition) -> reasonAt(condition, now).ifPresent(reason -> unmet.put(name, reason)));
        return unmet;
    }

    private static Optional<String> reasonAt(RecoveryCondition condition, Instant now) {
        try {
            return condition.unmetAt(now);
        } catch (RuntimeException e) {
            return Optional.of("could not be read: " + e.getMessage());
        }
    }

    /** Waits between two polls. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration pause) throws InterruptedException;
    }
}
