package org.ulpgc.tarantino.control.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.model.BookTask;
import org.ulpgc.tarantino.common.operations.Transition;
import org.ulpgc.tarantino.control.ports.LostMessages;
import org.ulpgc.tarantino.control.ports.QueueSizes;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RequeueLostMessagesCommandTest {

    private static final Instant NOW = Instant.parse("2026-10-21T10:05:00Z");

    private final LostBooks messages = new LostBooks();
    private final List<BookTask> downloadQueue = new ArrayList<>();
    private final List<BookTask> indexQueue = new ArrayList<>();
    private final RecordingTransitionLog log = new RecordingTransitionLog();

    @Test
    void requeuesAsManyOfTheOldestLostBooksAsTheQueueIsShort() {
        messages.waitingBooks(BookStatus.QUEUED, 5).lose(BookStatus.QUEUED, 1342, 84, 7);

        requeueWith(new Sizes(3, 0));

        assertEquals(List.of(new BookTask(1342, NOW), new BookTask(84, NOW)), downloadQueue);
    }

    @Test
    void aQueueThatIsNotEmptyButShortStillGetsItsMissingMessages() {
        messages.waitingBooks(BookStatus.DOWNLOADED, 10).lose(BookStatus.DOWNLOADED, 11);

        requeueWith(new Sizes(0, 9));

        assertEquals(List.of(new BookTask(11, NOW)), indexQueue);
    }

    @Test
    void requeuesNothingWhileEachQueueHoldsAMessageForEveryWaitingBook() {
        messages.waitingBooks(BookStatus.QUEUED, 2).lose(BookStatus.QUEUED, 1342)
                .waitingBooks(BookStatus.DOWNLOADED, 1).lose(BookStatus.DOWNLOADED, 11);

        requeueWith(new Sizes(2, 3));

        assertEquals(List.of(), downloadQueue);
        assertEquals(List.of(), indexQueue);
    }

    @Test
    void skipsABookThatSomeoneMovedOrEnqueuedFirstAndLogsEachRequeueThatMatched() {
        messages.waitingBooks(BookStatus.QUEUED, 2).lose(BookStatus.QUEUED, 1342, 84)
                .waitingBooks(BookStatus.DOWNLOADED, 1).lose(BookStatus.DOWNLOADED, 11);
        messages.movedFirst(84);

        requeueWith(new Sizes(0, 0));

        assertEquals(List.of(new BookTask(1342, NOW)), downloadQueue);
        assertEquals(List.of(Transition.book(1342, BookStatus.QUEUED, BookStatus.QUEUED),
                Transition.book(11, BookStatus.DOWNLOADED, BookStatus.DOWNLOADED)), log.transitions());
    }

    private void requeueWith(QueueSizes sizes) {
        new RequeueLostMessagesCommand(sizes, messages, downloadQueue::add, indexQueue::add, log,
                Clock.fixed(NOW, ZoneOffset.UTC)).execute();
    }

    private record Sizes(int downloads, int index) implements QueueSizes {
    }

    /** Books waiting in each state, the lost ones oldest first, and the ones another writer moved before the requeue. */
    private static final class LostBooks implements LostMessages {

        private final Map<BookStatus, Integer> waiting = new EnumMap<>(BookStatus.class);
        private final Map<BookStatus, List<Integer>> lost = new EnumMap<>(BookStatus.class);
        private final Set<Integer> movedFirst = new HashSet<>();

        LostBooks waitingBooks(BookStatus status, int books) {
            waiting.put(status, books);
            return this;
        }

        LostBooks lose(BookStatus status, Integer... oldestFirst) {
            lost.put(status, List.of(oldestFirst));
            return this;
        }

        void movedFirst(int bookId) {
            movedFirst.add(bookId);
        }

        @Override
        public int waiting(BookStatus status) {
            return waiting.getOrDefault(status, 0);
        }

        @Override
        public List<Integer> lost(BookStatus status, int limit) {
            return lost.getOrDefault(status, List.of()).stream().limit(limit).toList();
        }

        @Override
        public boolean requeue(int bookId, BookStatus status) {
            return !movedFirst.contains(bookId);
        }
    }
}
