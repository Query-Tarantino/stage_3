package org.ulpgc.tarantino.control.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.model.BookTask;
import org.ulpgc.tarantino.common.operations.Transition;
import org.ulpgc.tarantino.control.model.LostBook;
import org.ulpgc.tarantino.control.ports.LostMessages;
import org.ulpgc.tarantino.control.ports.QueueSizes;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RequeueLostMessagesCommandTest {

    private static final Instant START = Instant.parse("2026-10-21T10:05:00Z");
    private static final Instant ENQUEUED = Instant.parse("2026-10-21T10:00:00Z");
    private static final Duration REQUEUE = Duration.ofSeconds(20);
    private static final Duration ONE_PASS = Duration.ofSeconds(5);
    private static final Instant ONE_INTERVAL_LATER = START.plus(REQUEUE);

    private final LostBooks messages = new LostBooks();
    private final List<BookTask> downloadQueue = new ArrayList<>();
    private final List<BookTask> indexQueue = new ArrayList<>();
    private final RecordingTransitionLog log = new RecordingTransitionLog();
    private final ManualClock clock = new ManualClock(START);
    private final RequeueLostMessagesCommand command = new RequeueLostMessagesCommand(messages, messages,
            downloadQueue::add, indexQueue::add, log, clock, REQUEUE);

    @Test
    void requeuesAsManyOfTheOldestLostBooksAsTheQueueIsShortOnceTheyStayedLostAWholeInterval() {
        messages.waitingBooks(BookStatus.QUEUED, 5).lose(BookStatus.QUEUED, 1342, 84, 7).sizes(3, 0);

        passAndThenOneIntervalLater();

        assertEquals(List.of(new BookTask(1342, ONE_INTERVAL_LATER), new BookTask(84, ONE_INTERVAL_LATER)), downloadQueue);
    }

    @Test
    void requeuesNothingOnTheFirstPassThatFindsABookMissing() {
        messages.waitingBooks(BookStatus.DOWNLOADED, 10).lose(BookStatus.DOWNLOADED, 11).sizes(0, 9);

        command.execute();
        clock.advance(ONE_PASS);
        command.execute();

        assertEquals(List.of(), indexQueue);
    }

    @Test
    void aQueueThatIsNotEmptyButShortStillGetsItsMissingMessages() {
        messages.waitingBooks(BookStatus.DOWNLOADED, 10).lose(BookStatus.DOWNLOADED, 11).sizes(0, 9);

        passAndThenOneIntervalLater();

        assertEquals(List.of(new BookTask(11, ONE_INTERVAL_LATER)), indexQueue);
    }

    @Test
    void neverRequeuesABookAWorkerHeldInItsTransactionAndClaimedBeforeTheInterval() {
        messages.waitingBooks(BookStatus.DOWNLOADED, 3).lose(BookStatus.DOWNLOADED, 11, 12).sizes(0, 1);
        command.execute();
        messages.waitingBooks(BookStatus.DOWNLOADED, 1).lose(BookStatus.DOWNLOADED).sizes(0, 1);
        clock.advance(ONE_PASS);
        command.execute();
        messages.waitingBooks(BookStatus.DOWNLOADED, 3).lose(BookStatus.DOWNLOADED, 11, 12).sizes(0, 1);
        clock.advance(REQUEUE);

        command.execute();

        assertEquals(List.of(), indexQueue);
    }

    @Test
    void startsOverForABookThatWaitsAgainWithAnotherEnqueuedAt() {
        messages.waitingBooks(BookStatus.QUEUED, 1).lose(BookStatus.QUEUED, 1342).sizes(0, 0);
        command.execute();
        messages.enqueuedAgain(1342);
        clock.advance(REQUEUE);

        command.execute();

        assertEquals(List.of(), downloadQueue);
    }

    @Test
    void requeuesNothingWhileEachQueueHoldsAMessageForEveryWaitingBook() {
        messages.waitingBooks(BookStatus.QUEUED, 2).lose(BookStatus.QUEUED, 1342)
                .waitingBooks(BookStatus.DOWNLOADED, 1).lose(BookStatus.DOWNLOADED, 11).sizes(2, 3);

        passAndThenOneIntervalLater();

        assertEquals(List.of(), downloadQueue);
        assertEquals(List.of(), indexQueue);
    }

    @Test
    void skipsABookThatSomeoneMovedOrEnqueuedFirstAndLogsEachRequeueThatMatched() {
        messages.waitingBooks(BookStatus.QUEUED, 2).lose(BookStatus.QUEUED, 1342, 84)
                .waitingBooks(BookStatus.DOWNLOADED, 1).lose(BookStatus.DOWNLOADED, 11).sizes(0, 0);
        messages.movedFirst(84);

        passAndThenOneIntervalLater();

        assertEquals(List.of(new BookTask(1342, ONE_INTERVAL_LATER)), downloadQueue);
        assertEquals(List.of(Transition.book(1342, BookStatus.QUEUED, BookStatus.QUEUED),
                Transition.book(11, BookStatus.DOWNLOADED, BookStatus.DOWNLOADED)), log.transitions());
    }

    private void passAndThenOneIntervalLater() {
        command.execute();
        clock.advance(REQUEUE);
        command.execute();
    }

    /**
     * Books waiting in each state, the lost ones oldest first, the ones another writer moved before the requeue, and the
     * messages each queue holds.
     */
    private static final class LostBooks implements LostMessages, QueueSizes {

        private final Map<BookStatus, Integer> waiting = new EnumMap<>(BookStatus.class);
        private final Map<BookStatus, List<Integer>> lost = new EnumMap<>(BookStatus.class);
        private final Map<Integer, Instant> enqueuedAt = new HashMap<>();
        private final Set<Integer> movedFirst = new HashSet<>();
        private int downloadsInQueue;
        private int indexInQueue;

        LostBooks waitingBooks(BookStatus status, int books) {
            waiting.put(status, books);
            return this;
        }

        LostBooks lose(BookStatus status, Integer... oldestFirst) {
            lost.put(status, List.of(oldestFirst));
            return this;
        }

        LostBooks sizes(int downloads, int index) {
            downloadsInQueue = downloads;
            indexInQueue = index;
            return this;
        }

        @Override
        public int downloads() {
            return downloadsInQueue;
        }

        @Override
        public int index() {
            return indexInQueue;
        }

        void movedFirst(int bookId) {
            movedFirst.add(bookId);
        }

        void enqueuedAgain(int bookId) {
            enqueuedAt.put(bookId, ENQUEUED.plusSeconds(1));
        }

        @Override
        public int waiting(BookStatus status) {
            return waiting.getOrDefault(status, 0);
        }

        @Override
        public List<LostBook> lost(BookStatus status, int limit) {
            return lost.getOrDefault(status, List.of()).stream()
                    .limit(limit)
                    .map(bookId -> new LostBook(bookId, enqueuedAt.getOrDefault(bookId, ENQUEUED)))
                    .toList();
        }

        @Override
        public boolean requeue(int bookId, BookStatus status) {
            return !movedFirst.contains(bookId);
        }
    }
}
