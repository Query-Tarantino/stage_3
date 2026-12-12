package org.ulpgc.tarantino.query.model;

/**
 * Snapshot-backed placement metrics supplied by the {@code query} role for {@code GET /internal/placement}
 * (SPEC §6.8): {@code index_version}, the {@code local} index copy counts in design {@code local}, the
 * {@code published_*} counts in design {@code grid}, and the optional {@code term} partition owner lookup.
 */
public record QueryPlacement(
        String indexVersion,
        LocalCounts local,
        GridPublishedCounts grid) {

    public static final QueryPlacement EMPTY = new QueryPlacement(null, null, null);

    /** Local in-memory copy counts while role {@code query} is active in design {@code local} (SPEC §6.8). */
    public record LocalCounts(long batches, long entries, long postings, long books) {
    }

    /** Logical published counts owned by this Hazelcast member against the active {@link Snapshot} (SPEC §6.8). */
    public record GridPublishedCounts(
            long publishedEntriesOwned,
            long publishedPostingsOwned,
            long publishedMetadataOwned) {

        public static final GridPublishedCounts ZERO = new GridPublishedCounts(0L, 0L, 0L);
    }

    /** Partition and owning member of a term in design {@code grid} for {@code ?term=} (SPEC §6.8). */
    public record TermPlacement(String term, int partition, String owner) {
    }
}
