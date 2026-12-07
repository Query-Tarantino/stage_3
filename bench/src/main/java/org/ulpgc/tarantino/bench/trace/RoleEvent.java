package org.ulpgc.tarantino.bench.trace;

import java.time.Instant;
import java.util.Objects;

/**
 * One {@code role} structured log line emitted by a worker on each role lifecycle transition (SPEC §4.8 and §13.3).
 *
 * <p>Format: {@code role name=<role> from=<from> to=<to> assignment=<n> at=<Instant> worker=<worker_id> node=<node>}.</p>
 */
public record RoleEvent(
        String role,
        State from,
        State to,
        long assignment,
        Instant at,
        String worker,
        String node) {

    /** Lifecycle states of a worker role (SPEC §13.3). */
    public enum State {
        STOPPED,
        STARTING,
        ACTIVE,
        STOPPING;

        /** Parses an exact lifecycle state name defined by SPEC §13.3. */
        public static State parse(String value) {
            Objects.requireNonNull(value, "role state must not be null");
            return switch (value) {
                case "STOPPED" -> STOPPED;
                case "STARTING" -> STARTING;
                case "ACTIVE" -> ACTIVE;
                case "STOPPING" -> STOPPING;
                default -> throw new IllegalArgumentException("Unknown role state: " + value);
            };
        }
    }

    public RoleEvent {
        Objects.requireNonNull(role, "role must not be null");
        Objects.requireNonNull(from, "from must not be null");
        Objects.requireNonNull(to, "to must not be null");
        Objects.requireNonNull(at, "at must not be null");
        Objects.requireNonNull(worker, "worker must not be null");
        Objects.requireNonNull(node, "node must not be null");
        if (role.isBlank()) {
            throw new IllegalArgumentException("role must not be blank");
        }
        if (assignment < 0L) {
            throw new IllegalArgumentException("assignment must be non-negative: " + assignment);
        }
        if (worker.isBlank()) {
            throw new IllegalArgumentException("worker must not be blank");
        }
        if (node.isBlank()) {
            throw new IllegalArgumentException("node must not be blank");
        }
    }
}
