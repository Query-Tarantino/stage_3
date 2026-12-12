package org.ulpgc.tarantino.query.ports;

import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.SearchContext;
import org.ulpgc.tarantino.query.model.SearchResult;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** The book metadata {@code query} reads for results, details and filters (SPEC §6.4 and §7). */
@FunctionalInterface
public interface MetadataReader {

    /** The results of the given books, read with a single {@code {_id: {$in: page}}} query, in any order. */
    List<SearchResult> results(int generation, Collection<Integer> bookIds);

    /**
     * This reader over {@code copy} only, so one search reads the copy it started with even if the refresher swaps in the
     * next one meanwhile (SPEC §11.2); a reader that keeps no local copy returns itself.
     */
    default MetadataReader pinned(LocalIndexCopy copy) {
        return this;
    }

    /** The results of the given books within what is left of the search's deadline (SPEC §6.1). */
    default List<SearchResult> results(int generation, Collection<Integer> bookIds,
                                       SearchContext context) {
        return results(generation, bookIds);
    }

    /** A book's details from {@code metadata_g<n>} for {@code GET /books/{book_id}} (SPEC §6.4). */
    default Optional<BookDetails> bookDetails(int generation, int bookId) {
        return Optional.empty();
    }

    /** The filter metadata (languages and year) of the given books to compute {@code GET /search/filters} (SPEC §6.4). */
    default Map<Integer, BookFilter> filters(int generation, Collection<Integer> bookIds) {
        return Map.of();
    }

    /** The book ids matching the given metadata filters (SPEC §7). */
    default Set<Integer> matchingBookIds(int generation, Collection<String> authorTerms, String language, Integer year) {
        return Set.of();
    }

    /** Releases any threads or resources owned by this reader when {@code QueryRole.stop()} completes (SPEC §13.3). */
    default void close() {
    }
}
