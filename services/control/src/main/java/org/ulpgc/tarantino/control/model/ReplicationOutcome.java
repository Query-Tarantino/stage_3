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
     * {@code 503}, which may come from the target as well as from this worker, or any other answer: another node that
     * holds the book is asked, and if none copies it, the repair tries again on its next pass.
     */
    UNAVAILABLE,

    /**
     * No answer at all, in time or otherwise: as {@code UNAVAILABLE}, and this worker is not asked again for the rest of
     * the pass, so a hung worker costs one timeout and not one per book.
     */
    NO_ANSWER
}
