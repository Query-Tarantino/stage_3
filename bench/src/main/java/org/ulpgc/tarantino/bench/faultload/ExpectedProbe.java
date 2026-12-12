package org.ulpgc.tarantino.bench.faultload;

import java.util.List;
import java.util.Objects;

/**
 * One expected probe answer from {@code workload/expected/probes.json} (SPEC §8.4 and §9).
 *
 * <p>Matches the shape emitted by {@code bench oracle} ({@code ExpectedResults} / {@code ExpectedAnswer}):
 * {@code {"query": "<term>", "total": <int>, "book_ids": [<int>, ...]}} where {@code book_ids} is the expected
 * ordered first page (at most 20 books).</p>
 */
public record ExpectedProbe(String query, int total, List<Integer> bookIds) {

    public ExpectedProbe {
        Objects.requireNonNull(query, "query must not be null");
        Objects.requireNonNull(bookIds, "bookIds must not be null");
        String trimmed = query.strip();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("probe query must not be blank");
        }
        if (total < 0) {
            throw new IllegalArgumentException("probe total must be non-negative: " + total);
        }
        for (Integer bookId : bookIds) {
            if (bookId == null || bookId < 1) {
                throw new IllegalArgumentException("probe book_id must be a positive integer: " + bookId);
            }
        }
        if (bookIds.size() > total) {
            throw new IllegalArgumentException(
                    "probe book_ids size (" + bookIds.size() + ") exceeds total (" + total + ")");
        }
        query = trimmed;
        bookIds = List.copyOf(bookIds);
    }

    /** Returns the public gateway search path {@code /documents/<words>} for this probe (SPEC §6.1 and §8.4). */
    public String path() {
        return FaultLoadSample.documentsPath(query);
    }
}
