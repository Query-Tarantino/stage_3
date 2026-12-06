package org.ulpgc.tarantino.bench.freshness;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * One book and one eligible backend of {@code freshness.csv} (SPEC §9): the acknowledged update, the backend's first
 * correct answer and their raw difference, both instants on the operator machine's clock. The outcome is
 * {@code visible}, {@code not_visible} when the backend gave up, or {@code not_published} when the update was never
 * acknowledged.
 */
public record FreshnessRow(FreshnessBook book, Backend backend, Optional<Instant> acknowledgedAt,
                           Optional<Instant> visibleAt) {

    public static final String HEADER = "book_id,term,worker_id,node,acknowledged_at,visible_at,raw_difference_ms,outcome";

    static final String VISIBLE = "visible";
    static final String NOT_VISIBLE = "not_visible";
    static final String NOT_PUBLISHED = "not_published";

    public boolean visible() {
        return acknowledgedAt.isPresent() && visibleAt.isPresent();
    }

    public String outcome() {
        if (acknowledgedAt.isEmpty()) {
            return NOT_PUBLISHED;
        }
        return visibleAt.isPresent() ? VISIBLE : NOT_VISIBLE;
    }

    /** The visible instant minus the acknowledged one, which the 10 ms resolution can make negative. */
    public Optional<Duration> rawDifference() {
        return visible() ? Optional.of(Duration.between(acknowledgedAt.get(), visibleAt.get())) : Optional.empty();
    }

    /** The difference that is counted: a negative raw difference counts as 0. */
    public Optional<Duration> countedDifference() {
        return rawDifference().map(difference -> difference.isNegative() ? Duration.ZERO : difference);
    }

    public String csvLine() {
        return String.join(",", String.valueOf(book.bookId()), book.term(), backend.workerId(), backend.node(),
                acknowledgedAt.map(Instant::toString).orElse(""), visibleAt.map(Instant::toString).orElse(""),
                rawDifference().map(difference -> String.valueOf(difference.toMillis())).orElse(""), outcome());
    }
}
