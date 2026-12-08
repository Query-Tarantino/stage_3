package org.ulpgc.tarantino.bench.fault;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * One row of {@code load/fault-load.csv.gz} (SPEC §9): its place in the open loop's plan, when the loop planned it and
 * when it left, its
 * answer, and the verdict on a probe. A {@code saturated} or {@code cancelled} request was never sent, or was cut by the
 * end of the load, so it is neither an answer nor a failure (§8.4).
 */
public record LoadRequest(long sequence, Instant scheduledAt, Optional<Instant> startedAt, OptionalInt status, OptionalLong latencyMicros, String requestId,
                   String workerId, String node, String indexVersion, String errorKind, String probe) {

    static final String SATURATED = "saturated";
    static final String CANCELLED = "cancelled";
    static final String TIMEOUT = "timeout";
    static final String CORRECT_PROBE = "ok";

    private static final int OK = 200;
    private static final double MICROSECONDS_PER_MILLISECOND = 1000;

    public boolean sent() {
        return !errorKind.equals(SATURATED) && !errorKind.equals(CANCELLED);
    }

    public boolean answered() {
        return errorKind.isEmpty() && status.orElse(0) == OK;
    }

    public boolean timedOut() {
        return errorKind.equals(TIMEOUT);
    }

    public boolean failed() {
        return sent() && !answered() && !timedOut();
    }

    public boolean incorrect() {
        return !probe.isEmpty() && !probe.equals(CORRECT_PROBE);
    }

    public Optional<Double> latencyMillis() {
        return answered() && latencyMicros.isPresent()
                ? Optional.of(latencyMicros.getAsLong() / MICROSECONDS_PER_MILLISECOND)
                : Optional.empty();
    }

    public Optional<Duration> startLag() {
        return startedAt.map(started -> Duration.between(scheduledAt, started));
    }
}
