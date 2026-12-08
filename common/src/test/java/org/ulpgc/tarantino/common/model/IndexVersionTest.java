package org.ulpgc.tarantino.common.model;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class IndexVersionTest {

    private static final String FIRST = "6716f0c2a1b2c3d4e5f60718";
    private static final String SECOND = "6716f0c2a1b2c3d4e5f60719";
    private static final String THIRD = "5f1c9e0a7b3d4c2100000000";

    @Test
    void namesAStateWithoutBatchesAfterTheHashOfNothing() {
        assertEquals("g1-b0-e3b0c442", IndexVersion.of(1, List.of()));
    }

    @Test
    void hashesTheIdsAscendingAndJoinedWithCommasAsShasumDoes() {
        assertEquals("g2-b2-460bd05a", IndexVersion.of(2, List.of(SECOND, FIRST)));
    }

    @Test
    void givesTheSameBatchesTheSameVersionInAnyOrder() {
        assertEquals(IndexVersion.of(1, List.of(FIRST, SECOND, THIRD)), IndexVersion.of(1, Set.of(THIRD, FIRST, SECOND)));
    }

    @Test
    void changesWithOneBatchMoreOrAnotherGeneration() {
        String version = IndexVersion.of(1, List.of(FIRST, SECOND));

        assertNotEquals(version, IndexVersion.of(1, List.of(FIRST, SECOND, THIRD)));
        assertNotEquals(version, IndexVersion.of(2, List.of(FIRST, SECOND)));
    }
}
