package org.ulpgc.tarantino.bench.fault;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

/** Waits for the declared recovery condition of a fault run after its restore (SPEC §8.4, step 6). */
@FunctionalInterface
interface Recovery {

    /** The first instant the condition held, or empty if it never did in time. */
    Optional<Instant> waitFrom(Path runDirectory, Instant restoredAt);
}
