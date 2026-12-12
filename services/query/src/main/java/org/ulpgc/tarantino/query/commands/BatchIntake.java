package org.ulpgc.tarantino.query.commands;

import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.Snapshot;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** What a design adds to the index state for the batches a refresh found new (SPEC §11.2 and §11.3). */
interface BatchIntake {

    /**
     * The next state, built on {@code base} and, in design {@code local}, on {@code current}; empty when design
     * {@code grid} lacks metadata of a new book while the cluster is safe, which makes the index degraded.
     */
    Optional<Intake> take(Snapshot base, Optional<LocalIndexCopy> current, List<String> newBatches, Map<String, List<Integer>> newBooks);

    /** The next snapshot, its copy in memory in design {@code local}, and how long each new batch took to load. */
    record Intake(Snapshot snapshot, Optional<LocalIndexCopy> copy, Map<String, Long> loadMillis) {
    }
}
