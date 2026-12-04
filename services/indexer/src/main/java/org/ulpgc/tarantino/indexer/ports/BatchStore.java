package org.ulpgc.tarantino.indexer.ports;

import org.ulpgc.tarantino.indexer.model.batch.Batch;
import org.ulpgc.tarantino.indexer.model.batch.BatchCounts;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** The indexer's writes on {@code batches_g<n>} and {@code book_states} (SPEC §5.1), each a single conditional write. */
public interface BatchStore {

    /** The target of a {@code RUNNING} rebuild, or the current generation (SPEC §5.4). */
    int writeGeneration();

    /** “Open a batch”, after ensuring the index of its generation's batches (SPEC §4.4). */
    Batch open(int generation);

    /** “Claim its books”: the books that are now {@code INDEXING} in the batch, ascending. */
    List<Integer> claim(Batch batch, Collection<Integer> bookIds);

    /** “Renew a batch”: false if the lease was lost, because the batch is no longer {@code WRITING} with its {@code claim_id}. */
    boolean renew(Batch batch);

    /** “Fail at indexing” with {@code NOT_IN_DATALAKE}: false if the book is no longer in the batch. */
    boolean failAtIndexing(Batch batch, int bookId);

    /**
     * “Release an unreadable book” with {@code DOCUMENT_UNAVAILABLE}: the book goes back to {@code DOWNLOADED} without a
     * message, and {@code control} enqueues it again (SPEC §4.6). False if it is no longer in the batch.
     */
    boolean releaseUnreadable(Batch batch, int bookId);

    /** “Publish a batch” with its books, ascending, and what it wrote: its {@code published_at}, or empty if its lease was lost. */
    Optional<Instant> publish(Batch batch, List<Integer> bookIds, BatchCounts counts);

    /**
     * Marks one book of the batch {@code PUBLISHED}, the second write of “Publish a batch”: false if it is no longer
     * {@code INDEXING} in the batch, because {@code control} completed it first (SPEC §5.3, step 3).
     */
    boolean markPublished(Batch batch, int bookId);
}
