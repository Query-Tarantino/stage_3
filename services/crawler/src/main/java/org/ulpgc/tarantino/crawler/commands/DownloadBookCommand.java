package org.ulpgc.tarantino.crawler.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.config.CrashPoint;
import org.ulpgc.tarantino.common.model.BookErrorCode;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.model.BookTask;
import org.ulpgc.tarantino.common.operations.Lease;
import org.ulpgc.tarantino.common.operations.Transition;
import org.ulpgc.tarantino.common.operations.TransitionLog;
import org.ulpgc.tarantino.crawler.model.ClaimedBook;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.model.book.DownloadedDocument;
import org.ulpgc.tarantino.crawler.ports.BookClaims;
import org.ulpgc.tarantino.crawler.ports.TaskQueue;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * One message of {@code books-to-download} (SPEC §5.1): it claims the book, ingests it on this worker's node, copies it
 * to the nodes of its placement (SPEC §4.6) and, once “Finish a download” records the nodes that hold it with the
 * document's digest and size, enqueues it in {@code books-to-index}. A download whose copies are not acknowledged fails
 * with {@code STORAGE_ERROR}. A failed download goes back to {@code books-to-download} only if “Fail a download” leaves it
 * {@code QUEUED}. A message whose claim fails is a duplicate or stale and is dropped.
 * While it holds the book, a heartbeat renews its lease with “Renew a book”, and once the lease is lost the book is
 * dropped before its next write. It passes the crawler's crash points of SPEC §8 on the way.
 */
public class DownloadBookCommand {

    private static final Logger LOGGER = LoggerFactory.getLogger(DownloadBookCommand.class);

    private final BookClaims claims;
    private final IngestBookCommand ingest;
    private final ReplicateDocumentCommand replicate;
    private final TaskQueue downloadQueue;
    private final TaskQueue indexQueue;
    private final TransitionLog log;
    private final Clock clock;
    private final Consumer<CrashPoint> crashPoints;
    private final Function<BooleanSupplier, Lease> heartbeats;

    public DownloadBookCommand(BookClaims claims, IngestBookCommand ingest, ReplicateDocumentCommand replicate, TaskQueue downloadQueue,
                               TaskQueue indexQueue, TransitionLog log, Clock clock, Consumer<CrashPoint> crashPoints,
                               Function<BooleanSupplier, Lease> heartbeats) {
        this.claims = claims;
        this.ingest = ingest;
        this.replicate = replicate;
        this.downloadQueue = downloadQueue;
        this.indexQueue = indexQueue;
        this.log = log;
        this.clock = clock;
        this.crashPoints = crashPoints;
        this.heartbeats = heartbeats;
    }

    public void execute(BookTask task) {
        claims.claim(task.bookId()).ifPresent(claimId -> executeClaimed(new ClaimedBook(task.bookId(), claimId, task.enqueuedAt())));
    }

    /** The job once the book of a message is claimed with “Claim a book” (SPEC §5.1). */
    private void executeClaimed(ClaimedBook book) {
        log.write(Transition.book(book.bookId(), BookStatus.QUEUED, BookStatus.DOWNLOADING).fromMessageEnqueuedAt(book.enqueuedAt()));
        crashPoints.accept(CrashPoint.CRAWLER_AFTER_CLAIM);
        try (Lease lease = heartbeats.apply(() -> claims.renew(book.bookId(), book.claimId()))) {
            download(book.bookId(), book.claimId(), lease);
        }
    }

    private void download(int bookId, String claimId, Lease lease) {
        Optional<IngestResult> ingested = ingest.execute(bookId, lease);
        if (ingested.isEmpty()) {
            logDropped(bookId);
            return;
        }
        IngestResult result = ingested.get();
        if (!result.succeeded()) {
            fail(bookId, claimId, result.failure(), lease);
            return;
        }
        crashPoints.accept(CrashPoint.CRAWLER_AFTER_DATALAKE_WRITE);
        replicate(bookId, claimId, result.document(), lease);
    }

    private void replicate(int bookId, String claimId, BookText document, Lease lease) {
        if (dropped(bookId, lease)) {
            return;
        }
        Optional<List<String>> locations = replicate.execute(document);
        if (locations.isEmpty()) {
            fail(bookId, claimId, BookErrorCode.STORAGE_ERROR, lease);
            return;
        }
        crashPoints.accept(CrashPoint.CRAWLER_AFTER_REPLICATION);
        finish(bookId, claimId, DownloadedDocument.on(locations.get(), document), lease);
    }

    private void finish(int bookId, String claimId, DownloadedDocument document, Lease lease) {
        if (dropped(bookId, lease) || !claims.finish(bookId, claimId, document)) {
            return;
        }
        log.write(Transition.book(bookId, BookStatus.DOWNLOADING, BookStatus.DOWNLOADED));
        crashPoints.accept(CrashPoint.CRAWLER_AFTER_DOWNLOADED);
        indexQueue.enqueue(new BookTask(bookId, clock.instant()));
    }

    private void fail(int bookId, String claimId, BookErrorCode reason, Lease lease) {
        if (dropped(bookId, lease)) {
            return;
        }
        Optional<BookStatus> outcome = claims.fail(bookId, claimId, reason);
        if (outcome.isEmpty()) {
            return;
        }
        log.write(Transition.book(bookId, BookStatus.DOWNLOADING, outcome.get()));
        LOGGER.warn("Book {} failed with {} and is {}", bookId, reason, outcome.get());
        if (outcome.get() == BookStatus.QUEUED) {
            downloadQueue.enqueue(new BookTask(bookId, clock.instant()));
        }
    }

    private static boolean dropped(int bookId, Lease lease) {
        if (!lease.lost()) {
            return false;
        }
        logDropped(bookId);
        return true;
    }

    private static void logDropped(int bookId) {
        LOGGER.warn("Book {} lost its lease and is dropped without writing anything else", bookId);
    }
}
