package org.ulpgc.tarantino.control.model;

import java.time.Instant;

/** A waiting book whose message seems lost, with the {@code enqueued_at} it had when step 4 found it (SPEC §5.3). */
public record LostBook(int bookId, Instant enqueuedAt) {
}
