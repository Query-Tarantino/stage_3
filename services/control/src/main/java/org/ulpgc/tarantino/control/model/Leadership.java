package org.ulpgc.tarantino.control.model;

import java.util.OptionalInt;

/**
 * The term this instance led in at its last beat (SPEC §5.3), written by the thread {@code leadership} and read by the
 * thread {@code reconciliation}.
 */
public final class Leadership {

    private volatile OptionalInt term = OptionalInt.empty();

    /** The term of the last beat, or empty while this instance follows. */
    public OptionalInt term() {
        return term;
    }

    public void follow(OptionalInt term) {
        this.term = term;
    }
}
