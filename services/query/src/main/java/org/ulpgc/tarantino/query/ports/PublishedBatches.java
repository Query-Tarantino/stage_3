package org.ulpgc.tarantino.query.ports;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** What the snapshot is read from: the generation pointer and the {@code PUBLISHED} batches (SPEC §7 and §11.3). */
public interface PublishedBatches {

    int currentGeneration();

    /** Reads {@code current.generation} and {@code current.degraded_at != null} in one read (SPEC §4.3 and §11.3). */
    default CurrentIndexState currentState() {
        return new CurrentIndexState(currentGeneration(), false);
    }

    /** Applies “Mark the index degraded” for {@code generation} in MongoDB (SPEC §5.1 and §11.3). */
    default void markDegraded(int generation) {
    }

    List<String> publishedBatchIds(int generation);

    /** The {@code book_ids} of each of the given batches. */
    Map<String, List<Integer>> bookIds(int generation, Collection<String> batchIds);

    /** Generation served by {@code query} and whether its pointer is already marked degraded. */
    record CurrentIndexState(int generation, boolean degraded) {
    }
}
