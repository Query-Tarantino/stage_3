package org.ulpgc.tarantino.bench.trace;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Operator-clock input describing one execution of a routing-trace case (SPEC §12.4).
 *
 * <p>All timestamps in this record are expressed on the operator machine's clock. End-of-repetition cleanup actions
 * (such as stopping {@code n4}) are represented with {@code counted = false} so their events remain visible while being
 * excluded from aggregated metrics.</p>
 */
public record TraceCaseInput(
        CaseKind kind,
        int repetition,
        boolean counted,
        String instance,
        Optional<String> endpoint,
        Instant commandAt,
        Optional<Instant> healthOkAt,
        Optional<Instant> readyOkAt,
        Optional<Instant> rejoinCommandAt,
        Optional<Instant> windowEndAt) {

    /** The four routing-trace cases defined in SPEC §12.4. */
    public enum CaseKind {
        JOIN,
        LEAVE,
        RECOVER,
        ROLE_MOVE
    }

    public TraceCaseInput {
        Objects.requireNonNull(kind, "kind must not be null");
        Objects.requireNonNull(instance, "instance must not be null");
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        Objects.requireNonNull(commandAt, "commandAt must not be null");
        Objects.requireNonNull(healthOkAt, "healthOkAt must not be null");
        Objects.requireNonNull(readyOkAt, "readyOkAt must not be null");
        Objects.requireNonNull(rejoinCommandAt, "rejoinCommandAt must not be null");
        Objects.requireNonNull(windowEndAt, "windowEndAt must not be null");
        if (repetition < 1) {
            throw new IllegalArgumentException("repetition must be >= 1: " + repetition);
        }
        if (instance.isBlank()) {
            throw new IllegalArgumentException("instance must not be blank");
        }
        endpoint = endpoint.map(String::strip).filter(text -> !text.isEmpty());
        if (windowEndAt.isPresent() && windowEndAt.get().isBefore(commandAt)) {
            throw new IllegalArgumentException("windowEndAt must not be before commandAt");
        }
        if (rejoinCommandAt.isPresent() && rejoinCommandAt.get().isBefore(commandAt)) {
            throw new IllegalArgumentException("rejoinCommandAt must not be before commandAt");
        }
        if (rejoinCommandAt.isPresent() && windowEndAt.isPresent()
                && rejoinCommandAt.get().isAfter(windowEndAt.get())) {
            throw new IllegalArgumentException("rejoinCommandAt must not be after windowEndAt");
        }
    }

    /** Convenience factory for single-command cases ({@code JOIN}, {@code LEAVE}, {@code RECOVER}). */
    public static TraceCaseInput singleCommand(
            CaseKind kind,
            int repetition,
            boolean counted,
            String instance,
            Optional<String> endpoint,
            Instant commandAt,
            Optional<Instant> healthOkAt,
            Optional<Instant> readyOkAt,
            Optional<Instant> windowEndAt) {
        return new TraceCaseInput(
                kind,
                repetition,
                counted,
                instance,
                endpoint,
                commandAt,
                healthOkAt,
                readyOkAt,
                Optional.empty(),
                windowEndAt);
    }

    /** Convenience factory for two-command {@link CaseKind#ROLE_MOVE} cases (remove query, then restore query). */
    public static TraceCaseInput roleMove(
            int repetition,
            boolean counted,
            String instance,
            Optional<String> endpoint,
            Instant removeCommandAt,
            Optional<Instant> restoreCommandAt,
            Optional<Instant> readyOkAt,
            Optional<Instant> windowEndAt) {
        return new TraceCaseInput(
                CaseKind.ROLE_MOVE,
                repetition,
                counted,
                instance,
                endpoint,
                removeCommandAt,
                Optional.empty(),
                readyOkAt,
                restoreCommandAt,
                windowEndAt);
    }
}
