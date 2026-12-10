package org.ulpgc.tarantino.bench.trace;

import java.util.Objects;
import java.util.Optional;

/**
 * Explicit representation of a trace metric that is either calculated or unavailable for a specific reason.
 *
 * <p>Prevents missing events, empty sample windows, unresolvable endpoints or ambiguous correlations from being
 * silently substituted with {@code 0}.</p>
 */
public record MetricValue<T>(Optional<T> value, Optional<UnavailableReason> unavailableReason) {

    /** Explicit cause explaining why a metric could not be calculated. */
    public enum UnavailableReason {
        MISSING_EVENT,
        INSUFFICIENT_SAMPLES,
        UNRESOLVABLE_INSTANCE,
        AMBIGUOUS_CORRELATION,
        INSUFFICIENT_DATA
    }

    public MetricValue {
        Objects.requireNonNull(value, "value must not be null");
        Objects.requireNonNull(unavailableReason, "unavailableReason must not be null");
        if (value.isPresent() == unavailableReason.isPresent()) {
            throw new IllegalArgumentException("Exactly one of value or unavailableReason must be present");
        }
    }

    /** Creates a calculated metric value. */
    public static <T> MetricValue<T> calculated(T value) {
        return new MetricValue<>(Optional.of(Objects.requireNonNull(value, "value must not be null")), Optional.empty());
    }

    /** Creates an unavailable metric value with an explicit reason. */
    public static <T> MetricValue<T> unavailable(UnavailableReason reason) {
        return new MetricValue<>(Optional.empty(), Optional.of(Objects.requireNonNull(reason, "reason must not be null")));
    }

    /** {@code true} when this metric holds a calculated value. */
    public boolean isCalculated() {
        return value.isPresent();
    }

    /** {@code true} when this metric could not be calculated. */
    public boolean isUnavailable() {
        return unavailableReason.isPresent();
    }

    /** Returns the calculated value or throws {@link IllegalStateException} when unavailable. */
    public T orElseThrow() {
        return value.orElseThrow(() -> new IllegalStateException("Metric unavailable: " + unavailableReason.orElseThrow()));
    }
}
