package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.commands.ComparisonBlock;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComparisonOperationTest {

    private static final ComparisonBlock PLAN_ONLY = new ComparisonBlock(null, null, null, Path.of("."), Clock.systemUTC());

    private final List<String> lines = new ArrayList<>();

    @Test
    void offersOneOperationPerExperimentOfTheBlock() {
        assertEquals(List.of("integration-test.design-comparison", "integration-test.grid-backups", "integration-test.doc-replicas",
                "integration-test.index-batch"), ComparisonOperation.all(PLAN_ONLY, Map.of()).stream().map(operation -> operation.name().toString()).toList());
    }

    @Test
    void plansOnlyTheRepetitionAndConfigurationsItIsGiven() throws Exception {
        Operation designComparison = operation(Map.of("TARANTINO_CONFIGURATIONS", "W4", "TARANTINO_DESIGNS", "grid"));

        int exit = designComparison.run(List.of("--dry-run", "--repetition", "2"), output());

        assertEquals(0, exit);
        assertEquals("Trial 1: design-grid-config-W4-rep-2: design grid at W4", lines.getLast());
    }

    @Test
    void refusesUnknownArgumentsConfigurationsAndRepetitions() throws Exception {
        assertEquals(2, operation(Map.of()).run(List.of("--fast"), output()));
        assertTrue(lines.getLast().startsWith("Usage: integration-test.design-comparison [--dry-run] [--repetition <n>]"), lines.toString());
        assertEquals(2, operation(Map.of("TARANTINO_CONFIGURATIONS", "W9")).run(List.of("--dry-run"), output()));
        assertEquals("Unknown configuration W9, expected one of W1 W2 W3 W4 W2P4", lines.getLast());
        assertEquals(2, operation(Map.of()).run(List.of("--dry-run", "--repetition", "4"), output()));
        assertEquals("--repetition is one of 1 to 3, not 4", lines.getLast());
    }

    private static Operation operation(Map<String, String> environment) {
        return ComparisonOperation.all(PLAN_ONLY, environment).getFirst();
    }

    private OperationOutput output() {
        return new OperationOutput() {
            @Override
            public void line(String text) {
                lines.add(text);
            }

            @Override
            public void run(String runId) {
            }
        };
    }
}
