package org.ulpgc.tarantino.common.grid;

import com.hazelcast.query.Predicate;
import com.hazelcast.query.Predicates;

/** The one query of the index maps (SPEC §4.2): the entries a batch wrote, which step 5 of SPEC §5.3 removes. */
public final class GridPredicates {

    private static final String KEY_ATTRIBUTE = "__key.";

    private GridPredicates() {
    }

    /** {@code __key.batch_id = batchId} on {@code postings-g<n>}. */
    public static Predicate<PostingKey, PostingSegment> postingsOfBatch(String batchId) {
        return Predicates.equal(KEY_ATTRIBUTE + PostingKeySerializer.BATCH_ID, batchId);
    }
}
