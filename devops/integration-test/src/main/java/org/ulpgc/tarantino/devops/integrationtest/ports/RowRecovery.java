package org.ulpgc.tarantino.devops.integrationtest.ports;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoveryRow;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoverySettings;

/** One run of a row of the process-failure matrix on a fresh development stack, with its exit code (SPEC §8.2). */
public interface RowRecovery {

    int recover(RecoveryRow row, RecoverySettings settings, OperationOutput output) throws InterruptedException;
}
