package org.ulpgc.tarantino.control.ports;

import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.control.model.LostBook;

import java.util.List;

/** The waiting books whose message was lost and “Requeue a lost message” (SPEC §5.1 and §5.3, step 4). */
public interface LostMessages {

    /** How many books are in {@code status}, {@code QUEUED} or {@code DOWNLOADED}: one message each should be waiting. */
    int waiting(BookStatus status);

    /**
     * Up to {@code limit} books in {@code status} whose {@code enqueued_at} is older than
     * {@code $$NOW − TARANTINO_REQUEUE_SECONDS}, the oldest first, each with its {@code enqueued_at} (SPEC §5.3, step 4).
     */
    List<LostBook> lost(BookStatus status, int limit);

    /** “Requeue a lost message” (SPEC §5.1): whether it matched, false if someone moved or enqueued the book first. */
    boolean requeue(int bookId, BookStatus status);
}
