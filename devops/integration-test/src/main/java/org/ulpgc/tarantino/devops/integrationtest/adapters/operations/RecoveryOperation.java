package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.integrationtest.adapters.BenchRunRecords;
import org.ulpgc.tarantino.devops.integrationtest.adapters.DockerDevStack;
import org.ulpgc.tarantino.devops.integrationtest.commands.RecoverRow;
import org.ulpgc.tarantino.devops.integrationtest.commands.RunLog;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoveryRow;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoverySettings;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoveryTimings;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code integration-test.recovery <row> [<design> [<take>]]}, which replaces {@code scripts/recovery/<nn>-<row>.sh}:
 * the design and the take default to {@code TARANTINO_INDEX_DESIGN} and {@code TARANTINO_QUEUE_TAKE}, as the scripts
 * read them, and then to {@code local} and {@code transactional} (SPEC §8.2 and §14.8).
 */
public final class RecoveryOperation implements Operation {

    public static final OperationName NAME = OperationName.parse(RecoverRow.OPERATION);
    private static final int WRONG_USAGE = 2;
    private static final String DESIGN = "TARANTINO_INDEX_DESIGN";
    private static final String TAKE = "TARANTINO_QUEUE_TAKE";

    private final ProcessRunner processes;
    private final Path root;
    private final Map<String, String> environment;

    public RecoveryOperation(ProcessRunner processes, Path root, Map<String, String> environment) {
        this.processes = processes;
        this.root = root;
        this.environment = Map.copyOf(environment);
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + " <" + String.join("|", RecoveryRow.ROWS.stream().map(RecoveryRow::number).toList()) + "> [<local|grid> [<transactional|plain>]]";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        Optional<RecoveryRow> row = arguments.isEmpty() || arguments.size() > 3 ? Optional.empty() : RecoveryRow.named(arguments.getFirst());
        String design = arguments.size() > 1 ? arguments.get(1) : environment.getOrDefault(DESIGN, "local");
        String take = arguments.size() > 2 ? arguments.get(2) : environment.getOrDefault(TAKE, "transactional");
        if (row.isEmpty() || !RecoverySettings.DESIGNS.contains(design) || !RecoverySettings.TAKES.contains(take)) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        RecoverySettings settings = new RecoverySettings(design, take);
        RunLog log = new RunLog(output);
        DockerDevStack stack = new DockerDevStack(processes, root, settings.variables(), log::line);
        return new RecoverRow(stack, new BenchRunRecords(), root, RecoveryTimings.SCRIPTS, Clock.systemUTC()).run(row.get(), settings, log);
    }
}
