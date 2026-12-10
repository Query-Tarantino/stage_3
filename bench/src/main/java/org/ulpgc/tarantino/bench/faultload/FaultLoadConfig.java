package org.ulpgc.tarantino.bench.faultload;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable configuration for the open-loop load generator of {@code bench fault-load} (SPEC §4.7, §8.4 and §12.4).
 *
 * <p>Defaults follow SPEC §4.7 and §8.4: 50 requests/s ({@code TARANTINO_FAULT_RATE}), 2 s request timeout and
 * bounded concurrency with explicit saturation handling so slow responses never back-pressure the tick scheduler or
 * accumulate unbounded tasks.</p>
 */
public record FaultLoadConfig(
        double ratePerSecond,
        Optional<Duration> duration,
        Duration requestTimeout,
        Duration connectTimeout,
        int maxInFlight,
        SaturationPolicy saturationPolicy,
        Duration maxSaturationWait,
        int maxPendingWaiters,
        Duration shutdownTimeout) {

    public static final double DEFAULT_RATE_PER_SECOND = 50.0;
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(2);
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(2);
    public static final int DEFAULT_MAX_IN_FLIGHT = 256;
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(5);

    private static final double NANOS_PER_SECOND = 1_000_000_000.0;

    /** Explicit behavior applied when {@link #maxInFlight()} concurrent requests are already active. */
    public enum SaturationPolicy {
        DROP,
        BOUNDED_WAIT
    }

    public FaultLoadConfig {
        if (!Double.isFinite(ratePerSecond) || ratePerSecond <= 0.0) {
            throw new IllegalArgumentException("ratePerSecond must be finite and positive: " + ratePerSecond);
        }
        Objects.requireNonNull(duration, "duration must not be null");
        if (duration.isPresent() && (duration.get().isZero() || duration.get().isNegative())) {
            throw new IllegalArgumentException("duration must be positive when present: " + duration.get());
        }
        validatePositiveDuration(requestTimeout, "requestTimeout");
        validatePositiveDuration(connectTimeout, "connectTimeout");
        if (maxInFlight < 1) {
            throw new IllegalArgumentException("maxInFlight must be >= 1: " + maxInFlight);
        }
        Objects.requireNonNull(saturationPolicy, "saturationPolicy must not be null");
        Objects.requireNonNull(maxSaturationWait, "maxSaturationWait must not be null");
        if (saturationPolicy == SaturationPolicy.BOUNDED_WAIT) {
            validatePositiveDuration(maxSaturationWait, "maxSaturationWait");
            if (maxPendingWaiters < 1) {
                throw new IllegalArgumentException("maxPendingWaiters must be >= 1 for BOUNDED_WAIT: " + maxPendingWaiters);
            }
        } else {
            if (maxSaturationWait.isNegative()) {
                throw new IllegalArgumentException("maxSaturationWait must not be negative: " + maxSaturationWait);
            }
            if (maxPendingWaiters < 0) {
                throw new IllegalArgumentException("maxPendingWaiters must not be negative: " + maxPendingWaiters);
            }
        }
        validatePositiveDuration(shutdownTimeout, "shutdownTimeout");
    }

    /** Creates a default SPEC-aligned open-loop configuration using {@link SaturationPolicy#DROP}. */
    public static FaultLoadConfig defaults() {
        return dropOnSaturation(
                DEFAULT_RATE_PER_SECOND,
                Optional.empty(),
                DEFAULT_REQUEST_TIMEOUT,
                DEFAULT_MAX_IN_FLIGHT);
    }

    /** Creates an open-loop configuration that drops excess ticks immediately as {@code SATURATED}. */
    public static FaultLoadConfig dropOnSaturation(
            double ratePerSecond,
            Optional<Duration> duration,
            Duration requestTimeout,
            int maxInFlight) {
        return new FaultLoadConfig(
                ratePerSecond,
                duration,
                requestTimeout,
                requestTimeout,
                maxInFlight,
                SaturationPolicy.DROP,
                Duration.ZERO,
                0,
                DEFAULT_SHUTDOWN_TIMEOUT);
    }

    /** Creates an open-loop configuration that waits up to {@code maxSaturationWait} with bounded pending waiters. */
    public static FaultLoadConfig boundedWaitOnSaturation(
            double ratePerSecond,
            Optional<Duration> duration,
            Duration requestTimeout,
            int maxInFlight,
            Duration maxSaturationWait,
            int maxPendingWaiters) {
        return new FaultLoadConfig(
                ratePerSecond,
                duration,
                requestTimeout,
                requestTimeout,
                maxInFlight,
                SaturationPolicy.BOUNDED_WAIT,
                maxSaturationWait,
                maxPendingWaiters,
                DEFAULT_SHUTDOWN_TIMEOUT);
    }

    /** Fixed inter-arrival interval derived from {@link #ratePerSecond()}. */
    public Duration interval() {
        long nanos = Math.max(1L, Math.round(NANOS_PER_SECOND / ratePerSecond));
        return Duration.ofNanos(nanos);
    }

    private static void validatePositiveDuration(Duration value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive: " + value);
        }
    }
}
