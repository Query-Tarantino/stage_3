package org.ulpgc.tarantino.query.model;

import org.ulpgc.tarantino.query.model.BatchSegment.CompactPostings;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable in-memory index copy of one generation in design {@code local} (SPEC §11.2). Requests read only this
 * copy without touching MongoDB or other nodes; a generation switch builds a new copy before swapping references.
 */
public record LocalIndexCopy(
        int generation,
        Map<String, BatchSegment> segments,
        Map<Integer, BookDetails> books) {

    public LocalIndexCopy {
        segments = Map.copyOf(segments);
        books = Map.copyOf(books);
    }

    public static LocalIndexCopy empty(int generation) {
        return new LocalIndexCopy(generation, Map.of(), Map.of());
    }

    public LocalIndexCopy withBatches(Map<String, BatchSegment> added) {
        if (added.isEmpty()) {
            return this;
        }
        Map<String, BatchSegment> nextSegments = new HashMap<>(segments);
        Map<Integer, BookDetails> nextBooks = new HashMap<>(books);
        added.forEach((batchId, segment) -> {
            nextSegments.put(batchId, segment);
            nextBooks.putAll(segment.books());
        });
        return new LocalIndexCopy(generation, nextSegments, nextBooks);
    }

    public List<TermPostings> postings(Collection<String> terms, Collection<String> batchIds) {
        List<TermPostings> collected = new ArrayList<>();
        for (String batchId : batchIds) {
            BatchSegment segment = segments.get(batchId);
            if (segment == null) {
                continue;
            }
            for (String term : terms) {
                CompactPostings compact = segment.postings().get(term);
                if (compact != null) {
                    collected.add(compact.toTermPostings(term));
                }
            }
        }
        return collected;
    }

    public List<SearchResult> results(Collection<Integer> bookIds) {
        List<SearchResult> results = new ArrayList<>(bookIds.size());
        for (Integer bookId : bookIds) {
            BookDetails details = books.get(bookId);
            if (details != null) {
                results.add(new SearchResult(details.bookId(), details.title(), details.author(),
                        details.language(), details.year()));
            }
        }
        return results;
    }

    public Optional<BookDetails> bookDetails(int bookId) {
        return Optional.ofNullable(books.get(bookId));
    }
}
