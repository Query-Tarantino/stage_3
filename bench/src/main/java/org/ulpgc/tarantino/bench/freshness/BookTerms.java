package org.ulpgc.tarantino.bench.freshness;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * The books {@code index-freshness} times (SPEC §9): the first {@value #BOOKS} of {@code workload/tranche2_ids.txt}, in
 * that order, whose term in {@code workload/expected/book-terms.json} is in at most {@value #MAX_BOOKS_WITH_TERM}
 * books of the corpus, so that one page of {@code limit=100} always holds the book. {@code book-terms.json} maps each
 * {@code book_id} of tranche 2 to {@code {"term": …, "books": …}}; a book of the tranche it lacks, or an entry without
 * both fields, fails the selection instead of changing which books are timed.
 */
public final class BookTerms {

    public static final int BOOKS = 30;
    public static final int MAX_BOOKS_WITH_TERM = 100;

    static final Path TRANCHE_2 = Path.of("tranche2_ids.txt");
    static final Path BOOK_TERMS = Path.of("expected", "book-terms.json");

    private static final String TERM = "term";
    private static final String BOOKS_WITH_TERM = "books";

    private BookTerms() {
    }

    /** The books to time, read from the workload directory; fails when fewer than {@value #BOOKS} qualify. */
    public static List<FreshnessBook> select(Path workload) throws IOException {
        JsonNode terms = TarantinoJson.mapper().readTree(workload.resolve(BOOK_TERMS).toFile());
        List<FreshnessBook> books = Files.readAllLines(workload.resolve(TRANCHE_2)).stream()
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .map(Integer::parseInt)
                .flatMap(bookId -> qualifying(bookId, terms.get(String.valueOf(bookId))).stream())
                .limit(BOOKS)
                .toList();
        if (books.size() < BOOKS) {
            throw new IllegalStateException("Only " + books.size() + " books of " + TRANCHE_2 + " have a term in at most "
                    + MAX_BOOKS_WITH_TERM + " books, and index-freshness times " + BOOKS);
        }
        return books;
    }

    private static Optional<FreshnessBook> qualifying(int bookId, JsonNode term) {
        if (term == null || !term.path(TERM).isTextual() || term.path(TERM).asText().isBlank()
                || !term.path(BOOKS_WITH_TERM).isInt()) {
            throw new IllegalStateException("Book " + bookId + " of " + TRANCHE_2 + " has no term and count in " + BOOK_TERMS);
        }
        if (term.path(BOOKS_WITH_TERM).asInt() > MAX_BOOKS_WITH_TERM) {
            return Optional.empty();
        }
        return Optional.of(new FreshnessBook(bookId, term.path(TERM).asText()));
    }
}
