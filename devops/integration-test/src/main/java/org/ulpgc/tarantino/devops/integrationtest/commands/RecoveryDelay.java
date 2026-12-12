package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The recovery delays of the queue-take runs of both takes, compared with each other and with Stage 2's, in a run of their
 * own with the hypotheses declared before any of them (SPEC §4.2, "Lost messages").
 */
public final class RecoveryDelay {

    public static final String OPERATION = "integration-test.recovery-delay";
    private static final String EXPERIMENT = "recovery-delay";
    private static final String RUNS = "benchmarks/runs";
    private static final String STAGE_2_RUN = "20261106-073911-recovery-delay-c1376c7";
    static final List<String> HYPOTHESES = List.of(
            "Input: the runs of integration-test.queue-take with both takes, rows 05 and 06 of SPEC 8.2 five times each, with scripts/recovery/recovery.env: TARANTINO_REQUEUE_SECONDS=10, TARANTINO_RECONCILE_SECONDS=3 and TARANTINO_HAZELCAST_FAILURE_SECONDS at its default, 10",
            "Each take's own hypotheses open its queue-take runs; these compare the two takes with each other and with Stage 2's run " + STAGE_2_RUN + ", whose rows 04 and 05 are rows 05 and 06 here",
            "H1: in row 06 the median reclaim_delay is lower with transactional than with plain, and in row 05 it is not higher: there every take of the dead worker must come back for control to requeue nothing",
            "H2: control requeues a smaller share of the books a crash left behind with transactional than with plain, where it requeues every one",
            "H3: with transactional, the median reclaim_delay of row 06 is under 5 s, near Stage 2's activemq-persistent for that row (5.0 s), the other take that gave a dead consumer's messages back",
            "H4: with plain, the median requeue_delay of each row is within 2 s of Stage 2's hazelcast (11.8 and 11.7 s), which took its messages the same way");

    private final RunRecords records;
    private final BenchTools bench;
    private final Path root;

    public RecoveryDelay(RunRecords records, BenchTools bench, Path root) {
        this.records = records;
        this.bench = bench;
        this.root = root;
    }

    public int run(List<String> recoveryRuns, Map<String, String> environment, OperationOutput output) {
        List<String> command = new ArrayList<>(List.of(OPERATION));
        command.addAll(recoveryRuns);
        String runId = records.open(root.resolve(RUNS), EXPERIMENT, command, environment);
        Path runDirectory = root.resolve(RUNS).resolve(runId);
        RunLog log = new RunLog(output);
        log.run(runId);
        log.line("Opened run " + runId + " over " + recoveryRuns.size() + " recovery runs");
        HYPOTHESES.forEach(log::line);
        List<String> arguments = new ArrayList<>(List.of("recovery-delay", runDirectory.toString()));
        recoveryRuns.stream().map(root::resolve).map(Path::toString).forEach(arguments::add);
        int exit = bench.bench(arguments, environment, log);
        records.close(runDirectory, environment);
        log.line("Results in " + root.relativize(runDirectory));
        log.keepIn(runDirectory.resolve("log.txt"));
        return exit;
    }
}
