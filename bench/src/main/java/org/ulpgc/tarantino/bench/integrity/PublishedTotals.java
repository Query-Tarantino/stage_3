package org.ulpgc.tarantino.bench.integrity;

import java.util.Collection;

/** Index entries, postings and books: summed {@code term_count}, {@code posting_count} and books of the {@code PUBLISHED} batches. */
public record PublishedTotals(long entries, long postings, long books) {

    static final PublishedTotals NONE = new PublishedTotals(0, 0, 0);

    static PublishedTotals sum(Collection<PublishedTotals> parts) {
        return new PublishedTotals(parts.stream().mapToLong(PublishedTotals::entries).sum(),
                parts.stream().mapToLong(PublishedTotals::postings).sum(),
                parts.stream().mapToLong(PublishedTotals::books).sum());
    }
}
