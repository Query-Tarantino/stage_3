package org.ulpgc.tarantino.bench.integrity;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** What the work checks of {@code bench integrity} read from MongoDB (SPEC §8.5). */
interface WorkReads {

    /** The {@code status} of each of {@code bookIds} that has a state. */
    Map<Integer, String> statusesOf(Collection<Integer> bookIds);

    /** The {@code book_ids} of each of {@code batchIds} found in {@code batches_g<generation>}, by its hexadecimal id. */
    Map<String, List<Integer>> bookIdsOfBatches(int generation, Collection<String> batchIds);
}
