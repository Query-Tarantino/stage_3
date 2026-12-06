package org.ulpgc.tarantino.bench.comparison;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CellTest {

    @Test
    void readsTheExperimentOfARunFromItsRunId() {
        assertEquals(Experiment.DESIGN_COMPARISON, Experiment.ofRun("20261209-101500-design-comparison-3f2a9c1"));
        assertEquals(Experiment.GRID_BACKUPS, Experiment.ofRun("20261209-121500-grid-backups-3f2a9c1"));
        assertThrows(IllegalArgumentException.class, () -> Experiment.ofRun("20261209-121500-index-freshness-grid-3f2a9c1"));
    }

    @Test
    void keepsTheConfigurationAndAnyOtherFactorAfterTheDesign() {
        Cell cell = Cell.of(Experiment.DESIGN_COMPARISON, "design=local,config=W2P4,clients=32");

        assertEquals(new Cell(Experiment.DESIGN_COMPARISON, "local", "W2P4,clients=32"), cell);
        assertEquals("W2P4", cell.configurationName());
        assertEquals("clients=32", cell.otherFactors());
    }

    @Test
    void comparesAVariantWithTheW4CellOfDesignComparisonOfItsDesign() {
        Cell backups = Cell.of(Experiment.GRID_BACKUPS, "backups=0,clients=32");
        Cell batch = Cell.of(Experiment.INDEX_BATCH, "batch=100,design=local");

        assertEquals(new Cell(Experiment.GRID_BACKUPS, "grid", "W4,backups=0,clients=32"), backups);
        assertEquals(new Cell(Experiment.DESIGN_COMPARISON, "grid", "W4,clients=32"), backups.base());
        assertEquals(new Cell(Experiment.DESIGN_COMPARISON, "local", "W4"), batch.base());
        assertEquals(new Cell(Experiment.DESIGN_COMPARISON, "local", "W4"), Cell.of(Experiment.DOC_REPLICAS, "replicas=1").base());
    }

    @Test
    void refusesARowWhoseDesignOrConfigurationItCannotTell() {
        assertThrows(IllegalArgumentException.class, () -> Cell.of(Experiment.INDEX_BATCH, "batch=100"));
        assertThrows(IllegalArgumentException.class, () -> Cell.of(Experiment.DESIGN_COMPARISON, "design=local,clients=32"));
    }
}
