package org.ulpgc.tarantino.control.commands;

import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.model.BookTask;
import org.ulpgc.tarantino.common.operations.Transition;
import org.ulpgc.tarantino.common.operations.TransitionLog;
import org.ulpgc.tarantino.control.ports.DownloadQueue;
import org.ulpgc.tarantino.control.ports.IndexQueue;
import org.ulpgc.tarantino.control.ports.LostMessages;
import org.ulpgc.tarantino.control.ports.QueueSizes;

import java.time.Clock;
import java.util.function.Consumer;

/**
 * Step 4 of the reconciliation (SPEC §5.3): when a queue holds fewer messages than books wait for it, {@code QUEUED} ones
 * for {@code books-to-download} and {@code DOWNLOADED} ones for {@code books-to-index}, requeues that many of the books
 * that have waited longer than {@code TARANTINO_REQUEUE_SECONDS}, the oldest first. A queue that is not empty can still
 * be short, as after a lost message of the index queue, so the count decides and not whether the queue is empty.
 */
public class RequeueLostMessagesCommand {

    private final QueueSizes sizes;
    private final LostMessages messages;
    private final DownloadQueue downloadQueue;
    private final IndexQueue indexQueue;
    private final TransitionLog log;
    private final Clock clock;

    public RequeueLostMessagesCommand(QueueSizes sizes, LostMessages messages, DownloadQueue downloadQueue,
                                      IndexQueue indexQueue, TransitionLog log, Clock clock) {
        this.sizes = sizes;
        this.messages = messages;
        this.downloadQueue = downloadQueue;
        this.indexQueue = indexQueue;
        this.log = log;
        this.clock = clock;
    }

    public void execute() {
        requeueMissing(sizes.downloads(), BookStatus.QUEUED, downloadQueue::enqueue);
        requeueMissing(sizes.index(), BookStatus.DOWNLOADED, indexQueue::enqueue);
    }

    private void requeueMissing(int messagesInQueue, BookStatus status, Consumer<BookTask> queue) {
        int missing = messages.waiting(status) - messagesInQueue;
        if (missing < 1) {
            return;
        }
        messages.lost(status, missing).stream()
                .filter(bookId -> messages.requeue(bookId, status))
                .forEach(bookId -> requeued(bookId, status, queue));
    }

    private void requeued(int bookId, BookStatus status, Consumer<BookTask> queue) {
        log.write(Transition.book(bookId, status, status));
        queue.accept(new BookTask(bookId, clock.instant()));
    }
}
