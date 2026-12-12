package org.ulpgc.tarantino.query.ports;

import org.ulpgc.tarantino.query.model.BatchSegment;

import java.util.Collection;

/** Loads one published batch into an immutable in-memory segment for design {@code local} (SPEC §11.2). */
@FunctionalInterface
public interface BatchLoader {

    BatchSegment load(int generation, String batchId, Collection<Integer> bookIds);
}
