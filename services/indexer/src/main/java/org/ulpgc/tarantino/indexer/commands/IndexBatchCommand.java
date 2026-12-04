package org.ulpgc.tarantino.indexer.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.config.CrashPoint;
import org.ulpgc.tarantino.common.model.BatchPublished;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.operations.CrashPoints;
import org.ulpgc.tarantino.common.operations.Lease;
import org.ulpgc.tarantino.common.operations.Transition;
import org.ulpgc.tarantino.common.operations.TransitionLog;
import org.ulpgc.tarantino.indexer.model.batch.Batch;
import org.ulpgc.tarantino.indexer.model.batch.BatchCounts;
import org.ulpgc.tarantino.indexer.model.book.BookLookup;
import org.ulpgc.tarantino.indexer.model.book.ParsedBook;
import org.ulpgc.tarantino.indexer.model.terms.BatchPostings;
import org.ulpgc.tarantino.indexer.model.terms.TermPostings;
import org.ulpgc.tarantino.indexer.ports.BatchAnnouncer;
import org.ulpgc.tarantino.indexer.ports.BatchStore;
import org.ulpgc.tarantino.indexer.ports.IndexWriter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Gatherers;

/**
 * Indexes one batch (SPEC §5.1): opens it in the write generation, claims its books, writes their metadata and
 * postings through the design's {@link IndexWriter} and publishes it with the terms and postings it wrote. Until it is
 * published nothing it wrote is visible; if its lease is lost first, it marks no book and announces nothing, and
 * {@code control} abandons it. The postings go in chunks of {@value #POSTINGS_PER_WRITE} terms, so a crash between two of
 * them leaves the batch half-written in either design. It stops at the indexer's crash points of SPEC §8.2. A heartbeat
 * renews the batch's lease while it is open; once the lease is lost, it writes nothing else and does not publish.
 */
public class IndexBatchCommand {

    private static final Logger LOGGER = LoggerFactory.getLogger(IndexBatchCommand.class);
    /** Terms per postings write, a {@code bulkWrite} or a {@code putAll}, which the batch-writing benchmark also uses. */
    public static final int POSTINGS_PER_WRITE = 1_000;

    private final BatchStore batches;
    private final BookReader reader;
    private final IndexWriter writer;
    private final BatchAnnouncer announcer;
    private final TransitionLog log;
    private final CrashPoints crashPoints;
    private final Function<BooleanSupplier, Lease> heartbeats;

    /** {@code heartbeats} starts renewing a lease with its “Renew” write, which answers whether it matched. */
    public IndexBatchCommand(BatchStore batches, BookReader reader, IndexWriter writer, BatchAnnouncer announcer, TransitionLog log,
                             CrashPoints crashPoints, Function<BooleanSupplier, Lease> heartbeats) {
        this.batches = batches;
        this.reader = reader;
        this.writer = writer;
        this.announcer = announcer;
        this.log = log;
        this.crashPoints = crashPoints;
        this.heartbeats = heartbeats;
    }

    /**
     * {@code books} maps each book of the batch to the {@code enqueued_at} of its message. Those messages are already
     * out of {@code books-to-index}, so the {@code after-dequeue} point comes first.
     */
    public void execute(Map<Integer, Instant> books) {
        crashPoints.hit(CrashPoint.INDEXER_AFTER_DEQUEUE);
        Batch batch = batches.open(batches.writeGeneration());
        log.write(Transition.batch(batch.batchId(), null, BatchStatus.WRITING, batch.generation()));
        try (Lease lease = heartbeats.apply(() -> batches.renew(batch))) {
            index(batch, books, lease);
        }
    }

    private void index(Batch batch, Map<Integer, Instant> books, Lease lease) {
        List<Integer> claimed = batches.claim(batch, books.keySet());
        claimed.forEach(bookId -> logClaim(batch, bookId, books.get(bookId)));
        indexClaimed(batch, claimed, lease);
    }

    private void logClaim(Batch batch, int bookId, Instant enqueuedAt) {
        log.write(Transition.book(bookId, BookStatus.DOWNLOADED, BookStatus.INDEXING)
                .inBatch(batch.batchId(), batch.generation()).fromMessageEnqueuedAt(enqueuedAt));
    }

    private void indexClaimed(Batch batch, List<Integer> claimed, Lease lease) {
        List<ParsedBook> parsed = new ArrayList<>();
        for (int bookId : claimed) {
            parse(batch, bookId, lease).ifPresent(parsed::add);
        }
        if (parsed.isEmpty()) {
            LOGGER.info("Batch {} has no books to index; it is left to expire", batch.batchId());
            return;
        }
        Optional<BatchCounts> written = write(batch, parsed, lease);
        if (written.isEmpty() || lease.lost()) {
            LOGGER.warn("Batch {} lost its lease while writing; control abandons it", batch.batchId());
            return;
        }
        publish(batch, parsed.stream().map(book -> book.metadata().bookId()).toList(), written.get());
    }

    /** A book that cannot be read now leaves the batch as unavailable, and one that is gone fails (SPEC §4.6). */
    private Optional<ParsedBook> parse(Batch batch, int bookId, Lease lease) {
        return switch (reader.find(bookId)) {
            case BookLookup.Found found -> Optional.of(reader.parse(found.text()));
            case BookLookup.Unavailable _ -> {
                releaseUnreadable(batch, bookId, lease);
                yield Optional.empty();
            }
            case BookLookup.Lost _ -> {
                failAtIndexing(batch, bookId, lease);
                yield Optional.empty();
            }
        };
    }

    /** Only while the batch keeps its lease: once it is lost, the job writes nothing else (SPEC §5.1). */
    private void releaseUnreadable(Batch batch, int bookId, Lease lease) {
        if (!lease.lost() && batches.releaseUnreadable(batch, bookId)) {
            log.write(Transition.book(bookId, BookStatus.INDEXING, BookStatus.DOWNLOADED).inBatch(batch.batchId(), batch.generation()));
        }
    }

    /** Only while the batch keeps its lease: once it is lost, the job writes nothing else (SPEC §5.1). */
    private void failAtIndexing(Batch batch, int bookId, Lease lease) {
        if (!lease.lost() && batches.failAtIndexing(batch, bookId)) {
            log.write(Transition.book(bookId, BookStatus.INDEXING, BookStatus.FAILED).inBatch(batch.batchId(), batch.generation()));
        }
    }

    /** Writes the batch's metadata and postings and counts what it wrote; empty as soon as its lease is lost before one of the writes. */
    private Optional<BatchCounts> write(Batch batch, List<ParsedBook> books, Lease lease) {
        if (lease.lost()) {
            return Optional.empty();
        }
        writer.writeMetadata(batch.generation(), books.stream().map(ParsedBook::metadata).toList());
        List<TermPostings> postings = BatchPostings.of(books.stream()
                .collect(Collectors.toMap(book -> book.metadata().bookId(), ParsedBook::frequencies)));
        for (List<TermPostings> chunk : postings.stream().gather(Gatherers.windowFixed(POSTINGS_PER_WRITE)).toList()) {
            if (lease.lost()) {
                return Optional.empty();
            }
            writer.writePostings(batch, chunk);
            crashPoints.hit(CrashPoint.INDEXER_DURING_BATCH_WRITE);
        }
        return Optional.of(BatchCounts.of(postings));
    }

    private void publish(Batch batch, List<Integer> bookIds, BatchCounts counts) {
        Optional<Instant> publishedAt = batches.publish(batch, bookIds, counts);
        if (publishedAt.isEmpty()) {
            LOGGER.warn("Batch {} lost its lease before publishing; control abandons it", batch.batchId());
            return;
        }
        log.write(Transition.batch(batch.batchId(), BatchStatus.WRITING, BatchStatus.PUBLISHED, batch.generation()));
        crashPoints.hit(CrashPoint.INDEXER_AFTER_PUBLISH);
        markPublished(batch, bookIds);
        crashPoints.hit(CrashPoint.INDEXER_AFTER_MARK);
        announcer.announce(new BatchPublished(batch.batchId(), batch.generation(), bookIds.size(), publishedAt.get()));
    }

    /** Logs the {@code INDEXING}→{@code PUBLISHED} line only of the books whose own write matched (SPEC §4.8). */
    private void markPublished(Batch batch, List<Integer> bookIds) {
        for (int bookId : bookIds) {
            if (batches.markPublished(batch, bookId)) {
                log.write(Transition.book(bookId, BookStatus.INDEXING, BookStatus.PUBLISHED).inBatch(batch.batchId(), batch.generation()));
            }
        }
    }
}
