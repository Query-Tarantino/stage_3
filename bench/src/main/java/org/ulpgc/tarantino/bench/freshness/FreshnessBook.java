package org.ulpgc.tarantino.bench.freshness;

/** A book of tranche 2 whose update is timed, and the term of {@code workload/expected/book-terms.json} that finds it. */
public record FreshnessBook(int bookId, String term) {
}
