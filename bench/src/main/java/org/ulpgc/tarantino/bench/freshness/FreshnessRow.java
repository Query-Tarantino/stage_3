package org.ulpgc.tarantino.bench.freshness;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * One book and one eligible backend of {@code freshness.csv} (SPEC §9): the acknowledged update, the backend's first
 * correct answer and their raw difference, both instants on the operator machine's clock. The outcome is
 * {@code visible}; {@code not_visible} when the backend gave up; {@code not_published} when the update was never
 * acknowledged; or {@code not_ingested} when the ingest did not queue the book as new, so nothing of it was timed.
 */
public record FreshnessRow(FreshnessBook book, Backend backend, boolean ingested, Optional<Instant> acknowledgedAt,
                           Optional<Instant> visibleAt) {

    public static final String HEADER = "book_id,term,worker_id,node,acknowledged_at,visible_at,raw_difference_ms,outcome";

    static final String VISIBLE = "visible";
    static final String NOT_VISIBLE = "not_visible";
    static final String NOT_PUBLISHED = "not_published";
    static final String NOT_INGESTED = "not_ingested";

    private static final String SEPARATOR = ",";
    private static final int BOOK_ID = 0;
    private static final int TERM = 1;
    private static final int WORKER_ID = 2;
    private static final int NODE = 3;
    private static final int ACKNOWLEDGED_AT = 4;
    private static final int VISIBLE_AT = 5;
    private static final int OUTCOME = 7;
    private static final int COLUMNS = 8;

    /** A row of {@code freshness.csv}, read back to summarise a run again; the backend's address is not kept there. */
    static FreshnessRow parse(String line) {
        String[] columns = line.split(SEPARATOR, -1);
        if (columns.length != COLUMNS) {
            throw new IllegalArgumentException("Not a freshness.csv row: " + line);
        }
        return new FreshnessRow(new FreshnessBook(Integer.parseInt(columns[BOOK_ID]), columns[TERM]),
                new Backend(columns[WORKER_ID], columns[NODE], URI.create("")), !NOT_INGESTED.equals(columns[OUTCOME]),
                instant(columns[ACKNOWLEDGED_AT]), instant(columns[VISIBLE_AT]));
    }

    public boolean visible() {
        return acknowledgedAt.isPresent() && visibleAt.isPresent();
    }

    public String outcome() {
        if (!ingested) {
            return NOT_INGESTED;
        }
        if (acknowledgedAt.isEmpty()) {
            return NOT_PUBLISHED;
        }
        return visibleAt.isPresent() ? VISIBLE : NOT_VISIBLE;
    }

    /** Whether the run lost this book's measurement, as opposed to a backend that never showed it. */
    public boolean unmeasured() {
        return !ingested || acknowledgedAt.isEmpty();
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
        return String.join(SEPARATOR, String.valueOf(book.bookId()), book.term(), backend.workerId(), backend.node(),
                acknowledgedAt.map(Instant::toString).orElse(""), visibleAt.map(Instant::toString).orElse(""),
                rawDifference().map(difference -> String.valueOf(difference.toMillis())).orElse(""), outcome());
    }

    private static Optional<Instant> instant(String column) {
        return column.isEmpty() ? Optional.empty() : Optional.of(Instant.parse(column));
    }
}
