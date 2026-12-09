package org.ulpgc.tarantino.query.model;

import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;

import java.util.Arrays;
import java.util.Map;

/**
 * Immutable local index segment for one published batch in design {@code local} (SPEC §11.2): primitive {@code int[]}
 * postings per term and the metadata and filter fields of the batch's books.
 */
public record BatchSegment(
        Map<String, CompactPostings> postings,
        Map<Integer, BookDetails> books,
        Map<Integer, BookFilter> filters) {

    public BatchSegment {
        postings = Map.copyOf(postings);
        books = Map.copyOf(books);
        filters = Map.copyOf(filters);
    }

    /** Primitive postings of one term inside a batch, ascending by {@code bookId} (SPEC §11.2). */
    public record CompactPostings(int[] bookIds, int[] tfs) {

        public CompactPostings {
            if (bookIds.length != tfs.length) {
                throw new IllegalArgumentException("bookIds and tfs must have equal length");
            }
            bookIds = bookIds.clone();
            tfs = tfs.clone();
        }

        public TermPostings toTermPostings(String term) {
            return new TermPostings(term,
                    Arrays.stream(bookIds).boxed().toList(),
                    Arrays.stream(tfs).boxed().toList());
        }
    }
}
