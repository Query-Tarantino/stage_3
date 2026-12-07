package org.ulpgc.tarantino.bench.trace;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * One {@code migration} structured log line emitted by the Hazelcast master in design {@code grid} when a partition
 * migration round finishes (SPEC §4.8, §11.3 and §12.4).
 *
 * <p>Format: {@code migration event=finished planned=<n> completed=<n> took_ms=<ms> at=<Instant> worker=<worker_id>
 * node=<node>}. The migration window is {@code [startedAt(), finishedAt()]} with
 * {@code startedAt() = finishedAt().minusMillis(tookMillis)}.</p>
 */
public record MigrationEvent(
        String event,
        int planned,
        int completed,
        long tookMillis,
        Instant finishedAt,
        String worker,
        String node) {

    public static final String EVENT_FINISHED = "finished";

    public MigrationEvent {
        Objects.requireNonNull(event, "event must not be null");
        Objects.requireNonNull(finishedAt, "finishedAt must not be null");
        Objects.requireNonNull(worker, "worker must not be null");
        Objects.requireNonNull(node, "node must not be null");
        if (event.isBlank()) {
            throw new IllegalArgumentException("event must not be blank");
        }
        if (planned < 0) {
            throw new IllegalArgumentException("planned must be non-negative: " + planned);
        }
        if (completed < 0) {
            throw new IllegalArgumentException("completed must be non-negative: " + completed);
        }
        if (tookMillis < 0L) {
            throw new IllegalArgumentException("tookMillis must be non-negative: " + tookMillis);
        }
        if (worker.isBlank()) {
            throw new IllegalArgumentException("worker must not be blank");
        }
        if (node.isBlank()) {
            throw new IllegalArgumentException("node must not be blank");
        }
    }

    /** Duration of the partition migration round. */
    public Duration duration() {
        return Duration.ofMillis(tookMillis);
    }

    /** Start of the migration window: {@code finishedAt - tookMillis}. */
    public Instant startedAt() {
        return finishedAt.minusMillis(tookMillis);
    }

    /** {@code true} when {@code instant} falls inside the closed migration window {@code [startedAt(), finishedAt()]}. */
    public boolean contains(Instant instant) {
        Objects.requireNonNull(instant, "instant must not be null");
        return !instant.isBefore(startedAt()) && !instant.isAfter(finishedAt);
    }
}
