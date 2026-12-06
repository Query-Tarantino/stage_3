package org.ulpgc.tarantino.bench.freshness;

import java.util.List;

/** What {@code bench freshness} asks of a running deployment (SPEC §6 and §9). */
public interface FreshnessCluster {

    /** The alive workers of {@code GET /control/workers}. */
    List<Backend> workers();

    /** Whether {@code GET /ready/query} of the worker answers {@code 200}: an eligible backend. */
    boolean ready(Backend backend);

    /**
     * {@code POST /ingest/{book_id}} through the gateway; whether it queued the book as new, a {@code 202} with the
     * state {@code QUEUED} (SPEC §6.2). Any other answer, such as the {@code 200} of a book ingested before, means the
     * update cannot be timed.
     */
    boolean ingest(int bookId);

    /** Whether {@code GET /index/status/{book_id}} through the gateway reads {@code PUBLISHED}. */
    boolean published(int bookId);

    /** Whether the book is in the answer of {@code GET /search?q=<term>&limit=100} at the worker's own address. */
    boolean shows(Backend backend, String term, int bookId);
}
