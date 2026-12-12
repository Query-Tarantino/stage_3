package org.ulpgc.tarantino.common.config;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** How a worker takes its messages (SPEC §4.2), selected with {@code TARANTINO_QUEUE_TAKE}. */
public enum QueueTake {
    TRANSACTIONAL,
    PLAIN;

    /** The value of {@code TARANTINO_QUEUE_TAKE}, its name in lower case. */
    public String variableValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Optional<QueueTake> of(String value) {
        return Arrays.stream(values()).filter(take -> take.variableValue().equals(value)).findFirst();
    }
}
