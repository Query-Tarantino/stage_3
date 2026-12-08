package org.ulpgc.tarantino.bench.manifest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * A node's clock against the operator machine's (SPEC §9): of five answers of {@code GET /internal/time}, the one with
 * the shortest round trip, and the node's clock minus the midpoint of that round trip on the operator machine. Its
 * round trip is also the operator machine's round-trip time to the node.
 */
public record ClockOffset(double offsetMs, double roundTripMs) {

    static final int ASKS = 5;

    private static final double NANOS_PER_MILLI = 1_000_000.0;
    private static final int HALVES = 2;

    public static ClockOffset measure(Clock operator, Supplier<Instant> nodeNow) {
        return IntStream.range(0, ASKS)
                .mapToObj(ask -> once(operator, nodeNow))
                .min(Comparator.comparingDouble(ClockOffset::roundTripMs))
                .orElseThrow();
    }

    private static ClockOffset once(Clock operator, Supplier<Instant> nodeNow) {
        Instant sent = operator.instant();
        Instant node = nodeNow.get();
        Duration roundTrip = Duration.between(sent, operator.instant());
        Instant midpoint = sent.plus(roundTrip.dividedBy(HALVES));
        return new ClockOffset(millis(Duration.between(midpoint, node)), millis(roundTrip));
    }

    private static double millis(Duration duration) {
        return duration.toNanos() / NANOS_PER_MILLI;
    }
}
