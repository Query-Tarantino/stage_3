package org.ulpgc.tarantino.bench.trace;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;

/**
 * One reconstructed event on the operator-clock timeline of a routing trace (SPEC §12.4).
 *
 * <p>Preserves all semantic fields required to render {@code trace.csv} later without freezing external CSV header
 * names.</p>
 */
public record TraceEvent(
        TraceCaseInput.CaseKind caseKind,
        int repetition,
        String instance,
        EventType eventType,
        Instant instant,
        double secondsSinceCommand,
        boolean counted) {

    private static final double NANOS_PER_SECOND = 1_000_000_000.0;

    /** Deterministic event ordering comparator across timestamps and equal-timestamp ties. */
    public static final Comparator<TraceEvent> ORDER = Comparator
            .comparing(TraceEvent::instant)
            .thenComparingInt(TraceEvent::repetition)
            .thenComparing(TraceEvent::caseKind)
            .thenComparing(TraceEvent::instance)
            .thenComparing(TraceEvent::eventType);

    /** Canonical internal event types reconstructed by {@link TraceAnalyzer}. */
    public enum EventType {
        COMMAND,
        HEALTH_OK,
        ROLE_QUERY_ACTIVE,
        ROLE_QUERY_STOPPED,
        READY_OK,
        CONSUL_PASSING,
        CONSUL_CRITICAL,
        ROUTING_ADDED,
        ROUTING_REMOVED,
        FIRST_ROUTED_REQUEST,
        FIRST_AFFECTED_REQUEST,
        REJOIN_COMMAND,
        MIGRATION_FINISHED
    }

    public TraceEvent {
        Objects.requireNonNull(caseKind, "caseKind must not be null");
        Objects.requireNonNull(instance, "instance must not be null");
        Objects.requireNonNull(eventType, "eventType must not be null");
        Objects.requireNonNull(instant, "instant must not be null");
        if (repetition < 1) {
            throw new IllegalArgumentException("repetition must be >= 1: " + repetition);
        }
        if (instance.isBlank()) {
            throw new IllegalArgumentException("instance must not be blank");
        }
        if (!Double.isFinite(secondsSinceCommand)) {
            throw new IllegalArgumentException("secondsSinceCommand must be finite: " + secondsSinceCommand);
        }
    }

    /** Creates an event computing {@code secondsSinceCommand} from {@code commandAt} to {@code instant}. */
    public static TraceEvent of(
            TraceCaseInput traceCase,
            EventType eventType,
            Instant instant) {
        Objects.requireNonNull(traceCase, "traceCase must not be null");
        Objects.requireNonNull(instant, "instant must not be null");
        double seconds = Duration.between(traceCase.commandAt(), instant).toNanos() / NANOS_PER_SECOND;
        return new TraceEvent(
                traceCase.kind(),
                traceCase.repetition(),
                traceCase.instance(),
                eventType,
                instant,
                seconds,
                traceCase.counted());
    }
}
