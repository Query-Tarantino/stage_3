package org.ulpgc.tarantino.bench.index;

/** The postings a deployment has published, for {@code index_postings_throughput} (SPEC §9). */
@FunctionalInterface
interface PublishedPostings {

    /** The sum of {@code posting_count} over the {@code PUBLISHED} batches of the current generation (SPEC §4.3). */
    long count();
}
