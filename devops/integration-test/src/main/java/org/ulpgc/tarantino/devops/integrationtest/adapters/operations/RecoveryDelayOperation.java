package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.adapters.BenchRunRecords;
import org.ulpgc.tarantino.devops.integrationtest.adapters.InProcessBench;
import org.ulpgc.tarantino.devops.integrationtest.commands.RecoveryDelay;

import java.nio.file.Path;
import java.util.List;

/** {@code integration-test.recovery-delay <recovery run dir>…}, which replaces {@code scripts/bench/recovery-delay.sh} (SPEC §14.8). */
public final class RecoveryDelayOperation implements Operation {

    public static final OperationName NAME = OperationName.parse(RecoveryDelay.OPERATION);
    private static final int WRONG_USAGE = 2;

    private final Path root;

    public RecoveryDelayOperation(Path root) {
        this.root = root;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + " <recovery run dir>...";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) {
        if (arguments.isEmpty()) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        return new RecoveryDelay(new BenchRunRecords(), new InProcessBench(), root).run(arguments, System.getenv(), output);
    }
}
