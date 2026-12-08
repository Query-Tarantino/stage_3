package org.ulpgc.tarantino.control.ports;

import org.ulpgc.tarantino.common.model.BookStatus;

import java.util.Map;
import java.util.Optional;

/** The counts {@code GET /control/status} answers: books per state, the current generation, the leader and the alive workers (SPEC §6.5). */
public interface StatusCounts {

    /** {@code current.generation}, the one {@code query} serves. */
    int currentGeneration();

    /** The {@code holder} of the leader lease while it is live, or nothing (SPEC §4.3 and §5.3). */
    Optional<String> leader();

    /** How many workers are alive by {@code TARANTINO_WORKER_TIMEOUT_SECONDS} (SPEC §4.3). */
    int workersAlive();

    /** How many books are in each state; a state without books may be missing. */
    Map<BookStatus, Long> booksByStatus();
}
