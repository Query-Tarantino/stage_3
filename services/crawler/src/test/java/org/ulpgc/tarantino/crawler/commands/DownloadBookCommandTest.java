package org.ulpgc.tarantino.crawler.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.config.CrashPoint;
import org.ulpgc.tarantino.common.model.BookErrorCode;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.model.BookTask;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.ReplicaLog;
import org.ulpgc.tarantino.common.operations.TransitionLog;
import org.ulpgc.tarantino.crawler.adapters.datalake.batch.BatchBasedDatalakeAdapter;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.model.book.DownloadedDocument;
import org.ulpgc.tarantino.crawler.model.book.NodeCopy;
import org.ulpgc.tarantino.crawler.model.failure.DownloadException;
import org.ulpgc.tarantino.crawler.ports.BookClaims;
import org.ulpgc.tarantino.crawler.ports.BookDownloader;
import org.ulpgc.tarantino.crawler.ports.PeerDocuments;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DownloadBookCommandTest {

    private static final Instant NOW = Instant.parse("2026-10-21T10:05:03Z");
    private static final BookTask TASK = new BookTask(1342, Instant.parse("2026-10-21T10:05:00Z"));
    private static final String RAW = "Title: Pride and Prejudice\n*** START OF THE PROJECT GUTENBERG EBOOK PRIDE ***\nbody\n"
            + "*** END OF THE PROJECT GUTENBERG EBOOK PRIDE ***";
    private static final WorkerIdentity IDENTITY = new WorkerIdentity("n1-w1", "n1");
    private static final List<WorkerAddress> ALIVE = List.of(new WorkerAddress("n1-w1", "n1", "n1.lab", 7000),
            new WorkerAddress("n3-w1", "n3", "n3.lab", 7000));
    private static final int REPLICAS = 2;

    @TempDir
    Path datalake;

    private final FakeClaims claims = new FakeClaims();
    private final List<BookTask> downloadQueue = new ArrayList<>();
    private final List<BookTask> indexQueue = new ArrayList<>();
    private final List<CrashPoint> reachedPoints = new ArrayList<>();
    private final RecordedLease lease = new RecordedLease();
    private final FakePeers peers = new FakePeers();

    @Test
    void storesAClaimedBookAndEnqueuesItForIndexing() {
        claims.queued.add(1342);

        command(bookId -> RAW).execute(TASK);

        assertTrue(Files.exists(datalake.resolve("1/1342.body.txt")));
        assertEquals(Set.of(1342), claims.finished);
        assertEquals(List.of(new BookTask(1342, NOW)), indexQueue);
    }

    @Test
    void finishesTheDownloadWithTheNodesThatHoldItAndTheDocumentsDigestAndSize() {
        claims.queued.add(1342);

        command(bookId -> RAW).execute(TASK);

        assertEquals(List.of("n3"), peers.sentTo);
        assertEquals(List.of(new DownloadedDocument(List.of("n1", "n3"), "3883cd162f1449db7e8fe731d35f3a52d0913fab023b94030885fb651cef3fe0", 30)),
                claims.documents);
    }

    @Test
    void failsWithAStorageErrorADownloadWhoseCopyNoOtherNodeAcknowledges() {
        claims.queued.add(1342);
        peers.acknowledging = false;

        command(bookId -> RAW).execute(TASK);

        assertEquals(List.of(BookErrorCode.STORAGE_ERROR), claims.failures);
        assertEquals(Set.of(), claims.finished);
        assertEquals(List.of(new BookTask(1342, NOW)), downloadQueue);
        assertEquals(List.of(), indexQueue);
    }

    @Test
    void dropsAMessageWhoseClaimFails() {
        command(bookId -> RAW).execute(TASK);

        assertFalse(Files.exists(datalake.resolve("1/1342.body.txt")));
        assertEquals(List.of(), indexQueue);
        assertEquals(List.of(), reachedPoints);
        assertEquals(0, lease.started());
    }

    @Test
    void renewsTheLeaseWithItsOwnClaimAndClosesItOnceTheDownloadEnds() {
        claims.queued.add(1342);

        command(bookId -> RAW).execute(TASK);

        assertTrue(lease.renew());
        assertEquals(List.of("claim-1342"), claims.renewals);
        assertTrue(lease.closed());
    }

    @Test
    void requeuesAFailedDownloadThatEndsQueued() {
        claims.queued.add(1342);

        command(failingWith(BookErrorCode.NETWORK_ERROR)).execute(TASK);

        assertEquals(List.of(BookErrorCode.NETWORK_ERROR), claims.failures);
        assertEquals(List.of(new BookTask(1342, NOW)), downloadQueue);
        assertEquals(List.of(), indexQueue);
    }

    @Test
    void neitherFinishesNorEnqueuesAFailedDownloadThatEndsFailed() {
        claims.queued.add(1342);
        claims.failedDownloadsEnd = BookStatus.FAILED;

        command(failingWith(BookErrorCode.NOT_FOUND)).execute(TASK);

        assertEquals(List.of(BookErrorCode.NOT_FOUND), claims.failures);
        assertEquals(Set.of(), claims.finished);
        assertEquals(List.of(), downloadQueue);
        assertEquals(List.of(), indexQueue);
    }

    @Test
    void doesNotRequeueAFailedDownloadWhoseLeaseWasLost() {
        claims.queued.add(1342);
        claims.leaseLost = true;

        command(failingWith(BookErrorCode.NETWORK_ERROR)).execute(TASK);

        assertEquals(List.of(), downloadQueue);
    }

    @Test
    void doesNotFailABookWhenMongoFailsWhileFinishingIt() {
        claims.queued.add(1342);
        claims.mongoDown = true;

        assertThrows(IllegalStateException.class, () -> command(bookId -> RAW).execute(TASK));

        assertEquals(List.of(), claims.failures);
        assertEquals(List.of(), downloadQueue);
        assertTrue(lease.closed());
    }

    @Test
    void doesNotEnqueueABookWhoseLeaseWasLost() {
        claims.queued.add(1342);
        claims.leaseLost = true;

        command(bookId -> RAW).execute(TASK);

        assertEquals(List.of(), indexQueue);
    }

    @Test
    void dropsABookWhoseLeaseIsLostBeforeItReachesTheDatalake() {
        claims.queued.add(1342);
        lease.loseAfterChecks(0);

        command(bookId -> RAW).execute(TASK);

        assertFalse(Files.exists(datalake.resolve("1/1342.header.txt")));
        assertEquals(Set.of(), claims.finished);
        assertEquals(List.of(), claims.failures);
        assertEquals(List.of(), indexQueue);
        assertEquals(List.of(), downloadQueue);
        assertTrue(lease.closed());
    }

    @Test
    void dropsABookWhoseLeaseIsLostBeforeCopyingIt() {
        claims.queued.add(1342);
        lease.loseAfterChecks(1);

        command(bookId -> RAW).execute(TASK);

        assertTrue(Files.exists(datalake.resolve("1/1342.body.txt")));
        assertEquals(List.of(), peers.sentTo);
        assertEquals(Set.of(), claims.finished);
        assertEquals(List.of(), indexQueue);
        assertEquals(List.of(CrashPoint.CRAWLER_AFTER_CLAIM, CrashPoint.CRAWLER_AFTER_DATALAKE_WRITE), reachedPoints);
    }

    @Test
    void dropsABookWhoseLeaseIsLostBeforeFinishingTheDownload() {
        claims.queued.add(1342);
        lease.loseAfterChecks(2);

        command(bookId -> RAW).execute(TASK);

        assertEquals(List.of("n3"), peers.sentTo);
        assertEquals(Set.of(), claims.finished);
        assertEquals(List.of(), claims.failures);
        assertEquals(List.of(), indexQueue);
    }

    @Test
    void dropsAFailedDownloadWhoseLeaseIsLostBeforeFailingIt() {
        claims.queued.add(1342);
        lease.loseAfterChecks(1);

        command(failingWith(BookErrorCode.NETWORK_ERROR)).execute(TASK);

        assertEquals(List.of(), claims.failures);
        assertEquals(List.of(), downloadQueue);
    }

    @Test
    void passesTheCrashPointsOfAFinishedDownloadInOrder() {
        claims.queued.add(1342);

        command(bookId -> RAW).execute(TASK);

        assertEquals(List.of(CrashPoint.CRAWLER_AFTER_CLAIM, CrashPoint.CRAWLER_AFTER_DATALAKE_WRITE, CrashPoint.CRAWLER_AFTER_REPLICATION,
                CrashPoint.CRAWLER_AFTER_DOWNLOADED), reachedPoints);
    }

    @Test
    void stopsAfterTheClaimBeforeWritingTheDatalake() {
        claims.queued.add(1342);

        assertThrows(Halted.class, () -> command(bookId -> RAW, haltAt(CrashPoint.CRAWLER_AFTER_CLAIM)).execute(TASK));

        assertFalse(Files.exists(datalake.resolve("1/1342.header.txt")));
        assertEquals(Set.of(), claims.finished);
    }

    @Test
    void stopsAfterTheDatalakeWriteBeforeFinishingTheDownload() {
        claims.queued.add(1342);

        assertThrows(Halted.class, () -> command(bookId -> RAW, haltAt(CrashPoint.CRAWLER_AFTER_DATALAKE_WRITE)).execute(TASK));

        assertTrue(Files.exists(datalake.resolve("1/1342.body.txt")));
        assertEquals(Set.of(), claims.finished);
    }

    @Test
    void stopsAfterTheReplicationBeforeFinishingTheDownload() {
        claims.queued.add(1342);

        assertThrows(Halted.class, () -> command(bookId -> RAW, haltAt(CrashPoint.CRAWLER_AFTER_REPLICATION)).execute(TASK));

        assertEquals(List.of("n3"), peers.sentTo);
        assertEquals(Set.of(), claims.finished);
    }

    @Test
    void stopsAfterTheFinishedDownloadBeforeEnqueuingItForIndexing() {
        claims.queued.add(1342);

        assertThrows(Halted.class, () -> command(bookId -> RAW, haltAt(CrashPoint.CRAWLER_AFTER_DOWNLOADED)).execute(TASK));

        assertEquals(Set.of(1342), claims.finished);
        assertEquals(List.of(), indexQueue);
    }

    private DownloadBookCommand command(BookDownloader downloader) {
        return command(downloader, reachedPoints::add);
    }

    private DownloadBookCommand command(BookDownloader downloader, Consumer<CrashPoint> crashPoints) {
        IngestBookCommand ingest = new IngestBookCommand(downloader, new BatchBasedDatalakeAdapter(datalake));
        ReplicateDocumentCommand replicate = new ReplicateDocumentCommand("n1", REPLICAS, () -> ALIVE, peers, new ReplicaLog(IDENTITY));
        return new DownloadBookCommand(claims, ingest, replicate, downloadQueue::add, indexQueue::add, new TransitionLog(IDENTITY),
                Clock.fixed(NOW, ZoneOffset.UTC), crashPoints, lease::start);
    }

    private static BookDownloader failingWith(BookErrorCode reason) {
        return bookId -> {
            throw new DownloadException(reason, reason.name());
        };
    }

    private static Consumer<CrashPoint> haltAt(CrashPoint configured) {
        return point -> {
            if (point == configured) {
                throw new Halted();
            }
        };
    }

    private static final class Halted extends RuntimeException {
    }

    private static final class FakePeers implements PeerDocuments {

        private final List<String> sentTo = new ArrayList<>();
        private boolean acknowledging = true;

        @Override
        public Optional<NodeCopy> send(WorkerAddress target, BookText document) {
            sentTo.add(target.node());
            return acknowledging
                    ? Optional.of(new NodeCopy(document.bookId(), target.node(), document.sha256(), document.bytes()))
                    : Optional.empty();
        }
    }

    private static final class FakeClaims implements BookClaims {

        private final Set<Integer> queued = new HashSet<>();
        private final Set<Integer> finished = new HashSet<>();
        private final List<DownloadedDocument> documents = new ArrayList<>();
        private final List<BookErrorCode> failures = new ArrayList<>();
        private final List<String> renewals = new ArrayList<>();
        private BookStatus failedDownloadsEnd = BookStatus.QUEUED;
        private boolean leaseLost;
        private boolean mongoDown;

        @Override
        public Optional<String> claim(int bookId) {
            return queued.remove(bookId) ? Optional.of("claim-" + bookId) : Optional.empty();
        }

        @Override
        public boolean renew(int bookId, String claimId) {
            renewals.add(claimId);
            return !leaseLost;
        }

        @Override
        public boolean finish(int bookId, String claimId, DownloadedDocument document) {
            if (mongoDown) {
                throw new IllegalStateException("Mongo does not answer");
            }
            boolean matched = !leaseLost && ("claim-" + bookId).equals(claimId) && finished.add(bookId);
            if (matched) {
                documents.add(document);
            }
            return matched;
        }

        @Override
        public Optional<BookStatus> fail(int bookId, String claimId, BookErrorCode reason) {
            if (leaseLost || !("claim-" + bookId).equals(claimId)) {
                return Optional.empty();
            }
            failures.add(reason);
            return Optional.of(failedDownloadsEnd);
        }
    }
}
