package org.ulpgc.tarantino.query.adapters.local;

import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.QueryNotReadyException;
import org.ulpgc.tarantino.query.model.SearchResult;
import org.ulpgc.tarantino.query.ports.MetadataReader;

import java.util.Collection;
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

    @Override
    public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
        if (bookIds.isEmpty()) {
            return List.of();
        }
        return copy(generation).results(bookIds);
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
