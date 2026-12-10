package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.commands.QueueTake;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.QueueTakePlan;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoverySettings;
import org.ulpgc.tarantino.devops.integrationtest.ports.RowRecovery;

import java.util.List;

/** {@code integration-test.queue-take <transactional|plain> [--dry-run]}, which replaces {@code scripts/bench/queue-take.sh} (SPEC §14.8). */
public final class QueueTakeOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("integration-test.queue-take");
    private static final String DRY_RUN = "--dry-run";
    private static final int WRONG_USAGE = 2;

    private final RowRecovery recovery;

    public QueueTakeOperation(RowRecovery recovery) {
        this.recovery = recovery;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + " <transactional|plain> [" + DRY_RUN + "]";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        boolean wellFormed = (arguments.size() == 1 || arguments.size() == 2 && arguments.get(1).equals(DRY_RUN))
                && RecoverySettings.TAKES.contains(arguments.getFirst());
        if (!wellFormed) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        return new QueueTake(recovery).run(new QueueTakePlan(arguments.getFirst()), arguments.size() == 2, output);
    }
}
