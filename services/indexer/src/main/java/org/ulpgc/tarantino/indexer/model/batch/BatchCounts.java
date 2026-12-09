package org.ulpgc.tarantino.indexer.model.batch;

import org.ulpgc.tarantino.indexer.model.terms.TermPostings;

import java.util.List;

/**
 * What a batch wrote, which “Publish a batch” stores as {@code term_count} and {@code posting_count} (SPEC §4.3): one
 * term per segment, and the pairs of term and book inside them.
 */
public record BatchCounts(int termCount, int postingCount) {

    public static BatchCounts of(List<TermPostings> written) {
        return new BatchCounts(written.size(), written.stream().mapToInt(term -> term.bookIds().size()).sum());
    }
}
