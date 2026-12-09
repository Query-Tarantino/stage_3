package org.ulpgc.tarantino.control.commands;

import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.model.BookTask;
import org.ulpgc.tarantino.common.operations.Transition;
import org.ulpgc.tarantino.common.operations.TransitionLog;
import org.ulpgc.tarantino.control.model.LostBook;
import org.ulpgc.tarantino.control.ports.DownloadQueue;
import org.ulpgc.tarantino.control.ports.IndexQueue;
import org.ulpgc.tarantino.control.ports.LostMessages;
import org.ulpgc.tarantino.control.ports.QueueSizes;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Step 4 of the reconciliation (SPEC §5.3): when a queue holds fewer messages than books wait for it, {@code QUEUED} ones
 * for {@code books-to-download} and {@code DOWNLOADED} ones for {@code books-to-index}, that many of the books that have
 * waited longer than {@code TARANTINO_REQUEUE_SECONDS}, the oldest first, are suspected lost. A queue that is not empty
 * can still be short, as after a lost message of the index queue, so the count decides and not whether the queue is
 * empty. A message a worker holds inside its open transaction is not counted by the queue's size either, so a suspect is
 * requeued only once it was already suspected, with the same {@code enqueued_at}, at least
 * {@code TARANTINO_REQUEUE_SECONDS} earlier: a held book is claimed long before, a lost one is still waiting. The
 * suspects live in this leader's memory, so a new leader only requeues one interval later.
 */
public class RequeueLostMessagesCommand {

    private final QueueSizes sizes;
    private final LostMessages messages;
    private final DownloadQueue downloadQueue;
    private final IndexQueue indexQueue;
    private final TransitionLog log;
    private final Clock clock;
    private final Duration requeueAfter;
    private final Map<BookStatus, Map<LostBook, Instant>> suspectedSince = new EnumMap<>(BookStatus.class);

    public RequeueLostMessagesCommand(QueueSizes sizes, LostMessages messages, DownloadQueue downloadQueue,
                                      IndexQueue indexQueue, TransitionLog log, Clock clock, Duration requeueAfter) {
        this.sizes = sizes;
        this.messages = messages;
        this.downloadQueue = downloadQueue;
        this.indexQueue = indexQueue;
        this.log = log;
        this.clock = clock;
        this.requeueAfter = requeueAfter;
    }

    public void execute() {
        requeueMissing(sizes.downloads(), BookStatus.QUEUED, downloadQueue::enqueue);
        requeueMissing(sizes.index(), BookStatus.DOWNLOADED, indexQueue::enqueue);
    }

    private void requeueMissing(int messagesInQueue, BookStatus status, Consumer<BookTask> queue) {
        int missing = messages.waiting(status) - messagesInQueue;
        List<LostBook> suspects = missing < 1 ? List.of() : messages.lost(status, missing);
        Instant now = clock.instant();
        Map<LostBook, Instant> earlier = suspectedSince.getOrDefault(status, Map.of());
        Map<LostBook, Instant> current = suspects.stream()
                .collect(Collectors.toMap(Function.identity(), suspect -> earlier.getOrDefault(suspect, now)));
        suspectedSince.put(status, current);
        suspects.stream()
                .filter(suspect -> !current.get(suspect).plus(requeueAfter).isAfter(now))
                .filter(suspect -> messages.requeue(suspect.bookId(), status))
                .forEach(suspect -> requeued(suspect.bookId(), status, queue));
    }

    private void requeued(int bookId, BookStatus status, Consumer<BookTask> queue) {
        log.write(Transition.book(bookId, status, status));
        queue.accept(new BookTask(bookId, clock.instant()));
    }
}
