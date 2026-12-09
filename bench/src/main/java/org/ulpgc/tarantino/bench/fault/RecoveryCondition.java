package org.ulpgc.tarantino.bench.fault;

import java.time.Instant;
import java.util.Optional;

/** One of the four parts of the declared recovery condition of a fault run (SPEC §8.4, step 6). */
@FunctionalInterface
interface RecoveryCondition {

    /** Empty when it holds at {@code now}, or why it does not. */
    Optional<String> unmetAt(Instant now);
}
