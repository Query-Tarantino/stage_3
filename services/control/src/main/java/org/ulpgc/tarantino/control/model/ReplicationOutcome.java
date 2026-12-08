package org.ulpgc.tarantino.control.model;

/** What a worker answered when asked to copy a book to another node (SPEC §6.8, {@code replicate}). */
public enum ReplicationOutcome {

    /** {@code 200}: the target acknowledged the copy. */
    COPIED,

    /** {@code 400}: the target node has no alive worker, so the next node of the placement is tried. */
    TARGET_WITHOUT_WORKER,

    /** {@code 404}: this worker's node does not hold the book, so another node that holds it is asked. */
    NOT_HELD,

    /**
     * {@code 503}, no answer in time or anything else: another node that holds the book is asked, and if none copies it,
     * the repair tries again on its next pass.
     */
    UNAVAILABLE
}
