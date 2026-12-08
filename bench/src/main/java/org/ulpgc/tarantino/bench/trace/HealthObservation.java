package org.ulpgc.tarantino.bench.trace;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Self-contained observation of one Consul health sample recorded on the operator machine's clock (SPEC §12.4).
 *
 * <p>Decoupled from {@code bench.health} and from the pending {@code health.csv} schema. Preserves
 * {@link State#UNKNOWN} when health cannot be determined and never turns Consul polling errors into
 * {@link State#CRITICAL}.</p>
 */
public record HealthObservation(
        Instant instant,
        Optional<String> workerId,
        Optional<String> address,
        OptionalInt port,
        State state) {

    /** Normalized Consul health state used by trace analysis. */
    public enum State {
        PASSING,
        WARNING,
        CRITICAL,
        MAINTENANCE,
        UNKNOWN
    }

    public HealthObservation {
        Objects.requireNonNull(instant, "instant must not be null");
        Objects.requireNonNull(workerId, "workerId must not be null");
        Objects.requireNonNull(address, "address must not be null");
        Objects.requireNonNull(port, "port must not be null");
        Objects.requireNonNull(state, "state must not be null");
        workerId = workerId.map(String::strip).filter(text -> !text.isEmpty());
        address = address.map(String::strip).filter(text -> !text.isEmpty());
        if (port.isPresent()) {
            int portValue = port.getAsInt();
            if (portValue < 1 || portValue > 65535) {
                throw new IllegalArgumentException("port must be in 1..65535: " + portValue);
            }
        }
        if (workerId.isEmpty() && address.isEmpty()) {
            throw new IllegalArgumentException("At least one of workerId or address must be present");
        }
    }

    /** Creates an observation with full worker identifier and endpoint details. */
    public static HealthObservation of(Instant instant, String workerId, String address, int port, State state) {
        return new HealthObservation(
                instant,
                Optional.ofNullable(workerId),
                Optional.ofNullable(address),
                OptionalInt.of(port),
                state);
    }

    /** Returns {@code address:port} when both address and port are present. */
    public Optional<String> endpoint() {
        if (address.isEmpty() || port.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(address.get() + ":" + port.getAsInt());
    }

    /**
     * Matches this observation against a target worker identifier and optional endpoint. When {@link #workerId()} is
     * present, matching requires an exact worker identifier match; otherwise falls back to exact endpoint matching.
     */
    public boolean matches(String targetWorkerId, Optional<String> targetEndpoint) {
        Objects.requireNonNull(targetWorkerId, "targetWorkerId must not be null");
        Objects.requireNonNull(targetEndpoint, "targetEndpoint must not be null");
        if (workerId.isPresent()) {
            return workerId.get().equals(targetWorkerId);
        }
        return targetEndpoint.isPresent() && endpoint().equals(targetEndpoint);
    }
}
