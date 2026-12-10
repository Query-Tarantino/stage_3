package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.integrationtest.commands.RecoverRow;
import org.ulpgc.tarantino.devops.integrationtest.commands.RunLog;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoveryRow;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoverySettings;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoveryTimings;
import org.ulpgc.tarantino.devops.integrationtest.ports.RowRecovery;

import java.nio.file.Path;
import java.time.Clock;

/** A row on the development stack of the distribution's root, through docker and bench (SPEC §8.2). */
public final class DevStackRowRecovery implements RowRecovery {

    private final ProcessRunner processes;
    private final Path root;

    public DevStackRowRecovery(ProcessRunner processes, Path root) {
        this.processes = processes;
        this.root = root;
    }

    @Override
    public int recover(RecoveryRow row, RecoverySettings settings, OperationOutput output) throws InterruptedException {
        RunLog log = new RunLog(output);
        DockerDevStack stack = new DockerDevStack(processes, root, settings.variables(), log::line);
        return new RecoverRow(stack, new BenchRunRecords(), root, RecoveryTimings.SCRIPTS, Clock.systemUTC()).run(row, settings, log);
    }
}
