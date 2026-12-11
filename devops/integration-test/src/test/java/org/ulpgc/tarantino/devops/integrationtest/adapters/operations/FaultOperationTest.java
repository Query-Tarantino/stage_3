package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.commands.FaultRun;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaultOperationTest {

    private static final FaultOperation PLAN_ONLY = new FaultOperation(new FaultRun(null, null, null, null, null, Path.of("."), Clock.systemUTC()));

    private final List<String> lines = new ArrayList<>();

    @Test
    void printsTheRowExpectationsAndEightStepsOnADryRun() throws Exception {
        assertEquals(0, PLAN_ONLY.run(List.of("F1-one-node", "grid", "--dry-run"), output()));

        assertEquals(11, lines.size());
        assertTrue(lines.getFirst().startsWith("Scenario: F1-one-node at W4; stops n3 at the same instant, failure kind stop"), lines.getFirst());
        assertTrue(lines.getLast().startsWith("Step 8: monitor.collect <run dir>"), lines.getLast());
    }

    @Test
    void refusesAnUnknownScenarioOrDesignAndARunTheScenarioDoesNotHave() throws Exception {
        assertEquals(2, PLAN_ONLY.run(List.of("F9-everything", "grid"), output()));
        assertEquals(2, PLAN_ONLY.run(List.of("F1-one-node", "mongo"), output()));
        assertEquals(2, PLAN_ONLY.run(List.of("F1-one-node", "local", "--run", "4"), output()));
        assertTrue(lines.getLast().endsWith("; F1-one-node has runs 1 to 3"), lines.getLast());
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
