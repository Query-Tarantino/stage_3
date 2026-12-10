package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.QueueTakePlan;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoveryRow;
import org.ulpgc.tarantino.devops.integrationtest.ports.RowRecovery;

import java.util.ArrayList;
import java.util.List;

/** The queue-take experiment of one take: its plan, then each of its runs on a fresh development stack (SPEC §4.2). */
public final class QueueTake {

    public static final String RUNS = "benchmarks/runs/";
    private static final int PASSED = 0;
    private static final int FAILED = 1;

    private final RowRecovery recovery;

    public QueueTake(RowRecovery recovery) {
        this.recovery = recovery;
    }

    public int run(QueueTakePlan plan, boolean dryRun, OperationOutput output) throws InterruptedException {
        plan.lines().forEach(output::line);
        if (dryRun) {
            return PASSED;
        }
        List<String> runDirectories = new ArrayList<>();
        int failures = 0;
        for (RecoveryRow row : plan.runs()) {
            if (recovery.recover(row, plan.settings(), opened(output, runDirectories)) != PASSED) {
                failures++;
            }
        }
        output.line("Runs of take " + plan.take() + ", " + failures + " of them failed bench recovery: " + String.join(" ", runDirectories));
        return failures == 0 ? PASSED : FAILED;
    }

    private static OperationOutput opened(OperationOutput output, List<String> runDirectories) {
        return new OperationOutput() {
            @Override
            public void line(String text) {
                output.line(text);
            }

            @Override
            public void run(String runId) {
                runDirectories.add(RUNS + runId);
                output.run(runId);
            }
        };
    }
}
