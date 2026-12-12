package org.ulpgc.tarantino.common.grid;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GridContractsTest {

    @Test
    void namesTheMapsOfAGenerationAndReadsTheGenerationBack() {
        assertEquals("postings-g12", GridContracts.postings(12));
        assertEquals("metadata-g3", GridContracts.metadata(3));
        assertEquals(12, GridContracts.generation(GridContracts.postings(12)));
        assertEquals(3, GridContracts.generation(GridContracts.metadata(3)));
    }
}
