package org.ulpgc.tarantino.devops.integrationtest.model.comparison;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComparisonExperimentsTest {

    @Test
    void designComparisonRunsEveryDesignOfEveryConfigurationInEachRepetition() {
        ComparisonExperiment experiment = ComparisonExperiments.designComparison(ComparisonExperiments.DESIGNS, ComparisonExperiments.DEFAULT_CONFIGURATIONS);

        List<Trial> trials = experiment.trials(List.of(1, 2, 3));

        assertEquals(24, trials.size());
        assertEquals("design-local-config-W1-rep-1", trials.getFirst().name());
        assertEquals("design-grid-config-W1-rep-1", trials.get(1).name());
        assertEquals("design-grid-config-W4-rep-3", trials.getLast().name());
        assertEquals("design-grid-config-W4-rep-3: design grid at W4", trials.getLast().describe());
        assertTrue(experiment.hypotheses().stream().noneMatch(hypothesis -> hypothesis.startsWith("Indexing H5")));
    }

    @Test
    void statesTheProcessScalingHypothesisOnlyWhenW2P4Runs() {
        ComparisonExperiment experiment = ComparisonExperiments.designComparison(List.of("grid"), List.of("W2P4"));

        assertTrue(experiment.hypotheses().stream().anyMatch(hypothesis -> hypothesis.startsWith("Indexing H5")));
        assertEquals(List.of("design-grid-config-W2P4-rep-2"), experiment.trials(List.of(2)).stream().map(Trial::name).toList());
    }

    @Test
    void describesAVariantWithoutSearchPhasesAsTheScriptDid() {
        Trial trial = ComparisonExperiments.docReplicas().trials(List.of(2)).getFirst();

        assertEquals("replicas-1-rep-2: design local at W4 with TARANTINO_DOCUMENT_REPLICAS=1, without search phases", trial.describe());
        assertFalse(ComparisonExperiments.indexBatch().searches());
        assertTrue(ComparisonExperiments.gridBackups().searches());
    }

    @Test
    void refusesUnknownOrRepeatedDesignsAndConfigurations() {
        assertEquals("Unknown configuration W5, expected one of W1 W2 W3 W4 W2P4",
                assertThrows(IllegalArgumentException.class, () -> ComparisonExperiments.designComparison(List.of("local"), List.of("W5"))).getMessage());
        assertEquals("Repeated design in grid grid",
                assertThrows(IllegalArgumentException.class, () -> ComparisonExperiments.designComparison(List.of("grid", "grid"), List.of("W4"))).getMessage());
        assertTrue(ComparisonExperiments.named("course-client", List.of(), List.of()).isEmpty());
    }
}
