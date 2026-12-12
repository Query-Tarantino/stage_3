package org.ulpgc.tarantino.query.adapters.local;

import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.QueryNotReadyException;
import org.ulpgc.tarantino.query.model.SearchResult;
import org.ulpgc.tarantino.query.ports.MetadataReader;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** Reads page results and book details strictly from the worker's {@link LocalIndexCopy} in design {@code local} (SPEC §11.2). */
public class LocalMetadataReader implements MetadataReader {

    private final Supplier<Optional<LocalIndexCopy>> copies;

    public LocalMetadataReader(Supplier<Optional<LocalIndexCopy>> copies) {
        this.copies = copies;
    }

    @Override
    public MetadataReader pinned(LocalIndexCopy loaded) {
        return new LocalMetadataReader(() -> Optional.of(loaded));
    }

    /** A book of the page without metadata is a {@code 503}, as in design {@code grid}: never part of a page (SPEC §11.3). */
    @Override
    public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
        if (bookIds.isEmpty()) {
            return List.of();
        }
        List<SearchResult> results = copy(generation).results(bookIds);
        if (results.size() < new HashSet<>(bookIds).size()) {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Incomplete local metadata for search page");
        }
        return results;
    }

    @Override
    public Optional<BookDetails> bookDetails(int generation, int bookId) {
        return copy(generation).bookDetails(bookId);
    }

    private LocalIndexCopy copy(int generation) {
        return copies.get()
                .filter(candidate -> candidate.generation() == generation)
                .orElseThrow(() -> new QueryNotReadyException("local index copy is not loaded for generation " + generation));
    }
}
