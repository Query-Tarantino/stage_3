package org.ulpgc.tarantino.crawler.commands;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.config.CrashPoint;
import org.ulpgc.tarantino.common.model.BookErrorCode;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.model.BookTask;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.TransitionLog;
import org.ulpgc.tarantino.crawler.adapters.datalake.batch.BatchBasedDatalakeAdapter;
import org.ulpgc.tarantino.crawler.model.book.DownloadedDocument;
import org.ulpgc.tarantino.crawler.ports.BookClaims;
import org.ulpgc.tarantino.crawler.ports.DownloadQueue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DownloadWorkerTest {

    private static final BookTask TASK = new BookTask(1342, Instant.parse("2026-10-21T10:05:00Z"));

    @TempDir
    Path datalake;

    private final List<Integer> claimedBooks = new ArrayList<>();
    private final List<CrashPoint> reachedPoints = new ArrayList<>();
    private final List<Integer> acknowledgedAfterClaims = new ArrayList<>();

    @AfterEach
    void clearInterruption() {
        Thread.interrupted();
    }

    @Test
    void passesAfterDequeueBeforeClaimingTheMessage() {
        worker(reachedPoints::add).run();

        assertEquals(List.of(CrashPoint.CRAWLER_AFTER_DEQUEUE), reachedPoints);
        assertEquals(List.of(1342), claimedBooks);
    }

    @Test
    void acknowledgesTheMessageOnceItsJobIsOver() {
        worker(reachedPoints::add).run();

        assertEquals(List.of(1), acknowledgedAfterClaims);
    }

    @Test
    void stopsAfterDequeueWithoutClaimingTheMessage() {
        Consumer<CrashPoint> haltAfterDequeue = point -> {
            throw new Halted();
        };

        assertThrows(Halted.class, () -> worker(haltAfterDequeue).run());

        assertEquals(List.of(), claimedBooks);
    }

    @Test
    void finishesTheBookItHoldsAndTakesNoOtherOnceAskedToStop() {
        AtomicReference<DownloadWorker> worker = new AtomicReference<>();
        List<Duration> takes = new ArrayList<>();
        DownloadQueue stoppedWhileHolding = new DownloadQueue() {
            @Override
            public Optional<BookTask> next(Duration wait) {
                takes.add(wait);
                worker.get().stop();
                return Optional.of(TASK);
            }

            @Override
            public void acknowledge() {
                acknowledgedAfterClaims.add(claimedBooks.size());
            }
        };
        worker.set(new DownloadWorker(stoppedWhileHolding, download(reachedPoints::add), reachedPoints::add));

        worker.get().run();

        assertEquals(1, takes.size());
        assertEquals(List.of(1342), claimedBooks);
        assertEquals(List.of(1), acknowledgedAfterClaims);
    }

    private DownloadWorker worker(Consumer<CrashPoint> crashPoints) {
        return new DownloadWorker(oneMessageThenStop(), download(crashPoints), crashPoints);
    }

    private DownloadBookCommand download(Consumer<CrashPoint> crashPoints) {
        return new DownloadBookCommand(new RecordingClaims(),
                new IngestBookCommand(bookId -> "", new BatchBasedDatalakeAdapter(datalake)), OnlyThisNode.replication("n1"), task -> {
        }, task -> {
        }, new TransitionLog(new WorkerIdentity("n1-w1", "n1")), Clock.systemUTC(), crashPoints, new RecordedLease()::start);
    }

    private DownloadQueue oneMessageThenStop() {
        List<BookTask> messages = new ArrayList<>(List.of(TASK));
        return new DownloadQueue() {
            @Override
            public Optional<BookTask> next(Duration wait) {
                if (messages.isEmpty()) {
                    Thread.currentThread().interrupt();
                    return Optional.empty();
                }
                return Optional.of(messages.removeFirst());
            }

            @Override
            public void acknowledge() {
                acknowledgedAfterClaims.add(claimedBooks.size());
            }
        };
    }

    private final class RecordingClaims implements BookClaims {

        @Override
        public Optional<String> claim(int bookId) {
            claimedBooks.add(bookId);
            return Optional.empty();
        }

        @Override
        public boolean renew(int bookId, String claimId) {
            return false;
        }

        @Override
        public boolean finish(int bookId, String claimId, DownloadedDocument document) {
            return false;
        }

        @Override
        public Optional<BookStatus> fail(int bookId, String claimId, BookErrorCode reason) {
            return Optional.empty();
        }
    }

    private static final class Halted extends Error {
    }
}
