package org.ulpgc.tarantino.common.grid;

import com.hazelcast.nio.serialization.DataSerializableFactory;
import com.hazelcast.nio.serialization.IdentifiedDataSerializable;

/** Builds the tasks of the executor {@code tarantino-query} and their results when they arrive (SPEC §4.2). */
final class GridTaskFactory implements DataSerializableFactory {

    static final int FACTORY_ID = 1;
    static final int TERM_POSTINGS_TASK = 1;
    static final int TERM_POSTINGS_RESULT = 2;

    @Override
    public IdentifiedDataSerializable create(int classId) {
        return switch (classId) {
            case TERM_POSTINGS_TASK -> new TermPostingsTask();
            case TERM_POSTINGS_RESULT -> new TermPostingsResult();
            default -> throw new IllegalArgumentException("No grid type has class id " + classId);
        };
    }
}
