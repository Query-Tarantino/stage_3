package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.QueueTakePlan;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueueTakeTest {

    private final List<String> lines = new ArrayList<>();
    private final List<String> recovered = new ArrayList<>();

    @Test
    void aDryRunPrintsTheTenRunsWithoutStartingAny() throws Exception {
        int exit = new QueueTake((row, settings, output) -> {
            recovered.add(row.number());
            return 0;
        }).run(new QueueTakePlan("plain"), true, collecting());

        assertEquals(0, exit);
        assertTrue(recovered.isEmpty());
        assertTrue(lines.contains("Run 10: integration-test.recovery 06-indexer-after-dequeue local plain, row 06 of SPEC 8.2, repetition 5"), lines.toString());
    }

    @Test
    void runsRowsFiveAndSixInTurnAndNamesEveryRunAndEveryFailure() throws Exception {
        int exit = new QueueTake((row, settings, output) -> {
            recovered.add(row.number() + " " + settings.design() + " " + settings.take());
            output.run("run-" + recovered.size());
            return recovered.size() == 2 ? 1 : 0;
        }).run(new QueueTakePlan("transactional"), false, collecting());

        assertEquals(1, exit);
        assertEquals(List.of("05 local transactional", "06 local transactional"), recovered.subList(0, 2));
        assertEquals(QueueTakePlan.RUNS_PER_ROW * QueueTakePlan.ROWS.size(), recovered.size());
        assertTrue(lines.getLast().startsWith("Runs of take transactional, 1 of them failed bench recovery: benchmarks/runs/run-1 benchmarks/runs/run-2"), lines.getLast());
    }

    private OperationOutput collecting() {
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
