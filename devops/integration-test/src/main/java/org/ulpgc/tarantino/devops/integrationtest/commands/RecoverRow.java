package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.integrationtest.model.recovery.ContainerState;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoveryRow;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoverySettings;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoveryTimings;
import org.ulpgc.tarantino.devops.integrationtest.ports.DevStack;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.function.Supplier;

/**
 * One row of the process-failure matrix on the development stack, as {@code scripts/recovery/<nn>-<row>.sh} ran it:
 * cause the failure, open the run with its {@code failed_at}, bring back what stopped and end with
 * {@code bench recovery}, which decides the exit code; the services' logs and the row's log stay in the run (SPEC §8.2).
 */
public final class RecoverRow {

    public static final String OPERATION = "integration-test.recovery";
    static final String CRASH_POINT = "TARANTINO_CRASH_AT";
    static final int CRASH_EXIT_CODE = 1;
    private static final String RUNS = "benchmarks/runs";
    private static final String QUEUED = "QUEUED";

    private final DevStack stack;
    private final RunRecords records;
    private final Path root;
    private final RecoveryTimings timings;
    private final Clock clock;

    public RecoverRow(DevStack stack, RunRecords records, Path root, RecoveryTimings timings, Clock clock) {
        this.stack = stack;
        this.records = records;
        this.root = root;
        this.timings = timings;
        this.clock = clock;
    }

    /** Runs the row, writing to the same log the stack's commands write to. */
    public int run(RecoveryRow row, RecoverySettings settings, RunLog log) throws InterruptedException {
        Run run = new Run(row, settings, log);
        try {
            stack.buildBench();
            return switch (row.failure()) {
                case CRASH -> crash(run);
                case PAUSE -> pause(run);
                case CONTROL_LEADER -> killControlLeader(run);
                case MONGO_STOPPED -> stopMongo(run);
                case QUERY_WORKER -> killWorkerWhileSearching(run);
            };
        } finally {
            run.close();
        }
    }

    private int crash(Run run) throws InterruptedException {
        stack.seedFromMirror();
        stack.freshStart(Map.of(CRASH_POINT, run.row.argument()), 1, RecoverySettings.CONTROLS);
        awaitArmedWorker(stack.workers(false).getFirst());
        stack.startMissing(RecoverySettings.WORKERS, RecoverySettings.CONTROLS);
        ContainerState crashed = awaitCrash();
        run.open(crashed.finishedAt());
        stack.restartWithoutCrashPoint(crashed.id(), run.directory().resolve("logs").resolve("worker-crashed.log"));
        stack.startMissing(RecoverySettings.WORKERS, RecoverySettings.CONTROLS);
        return run.recover();
    }

    private int pause(Run run) throws InterruptedException {
        seededStart();
        benchOrFail(List.of("wait", run.row.argument()));
        String paused = stack.workers(false).getFirst();
        String failedAt = now();
        stack.docker("pause", paused);
        Thread.sleep(timings.pauseLongerThanLease());
        stack.docker("unpause", paused);
        run.open(failedAt);
        return run.recover();
    }

    private int killControlLeader(Run run) throws InterruptedException {
        seededStart();
        benchOrFail(List.of("wait", QUEUED));
        String leader = stack.controlLeader();
        String failedAt = now();
        stack.docker("kill", leader);
        awaitAnotherLeader(leader);
        stack.docker("start", leader);
        run.open(failedAt);
        return run.recover();
    }

    private int stopMongo(Run run) throws InterruptedException {
        seededStart();
        benchOrFail(List.of("wait", QUEUED));
        String failedAt = now();
        stack.service("stop", "mongo");
        Thread.sleep(timings.mongoDown());
        stack.service("start", "mongo");
        run.open(failedAt);
        return run.recover();
    }

    private int killWorkerWhileSearching(Run run) throws InterruptedException {
        stack.freshStart(Map.of(), RecoverySettings.WORKERS, RecoverySettings.CONTROLS);
        run.open(clock.instant().plus(timings.beforeKill()).truncatedTo(ChronoUnit.MILLIS).toString());
        Future<Integer> recovery = CompletableFuture.supplyAsync(run::recover);
        Thread.sleep(timings.beforeKill());
        stack.docker("kill", stack.workers(false).getFirst());
        stack.startMissing(RecoverySettings.WORKERS, RecoverySettings.CONTROLS);
        try {
            return recovery.get();
        } catch (ExecutionException failed) {
            throw new IllegalStateException("bench recovery failed", failed.getCause());
        }
    }

    private void seededStart() {
        stack.seedFromMirror();
        stack.freshStart(Map.of(), RecoverySettings.WORKERS, RecoverySettings.CONTROLS);
    }

    private void benchOrFail(List<String> arguments) {
        int exit = stack.bench(arguments);
        if (exit != 0) {
            throw new IllegalStateException("bench " + String.join(" ", arguments) + " exited with " + exit);
        }
    }

    private void awaitArmedWorker(String armed) throws InterruptedException {
        until(() -> stack.state(armed).filter(ContainerState::healthyOrExited), timings.crashExit(),
                "The armed worker was neither healthy nor stopped within " + timings.crashExit().toSeconds() + " s");
    }

    private ContainerState awaitCrash() throws InterruptedException {
        return until(() -> stack.workers(true).stream().map(stack::state).flatMap(Optional::stream)
                        .filter(state -> state.exited() && state.exitCode() == CRASH_EXIT_CODE).findFirst(), timings.crashExit(),
                "No worker exited with code " + CRASH_EXIT_CODE + " within " + timings.crashExit().toSeconds() + " s");
    }

    private void awaitAnotherLeader(String killed) throws InterruptedException {
        until(() -> Optional.of(stack.controlLeader()).filter(leader -> !leader.equals(killed)), timings.takeover(),
                "No other control instance took the leadership within " + timings.takeover().toSeconds() + " s");
    }

    private <T> T until(Supplier<Optional<T>> condition, Duration timeout, String failure) throws InterruptedException {
        Instant deadline = clock.instant().plus(timeout);
        for (Optional<T> reached = condition.get(); ; reached = condition.get()) {
            if (reached.isPresent()) {
                return reached.get();
            }
            if (!clock.instant().isBefore(deadline)) {
                throw new IllegalStateException(failure);
            }
            Thread.sleep(timings.poll());
        }
    }

    private String now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS).toString();
    }

    /** The row's run: opened once the failure is known, closed with the services' logs and the row's log. */
    private final class Run {

        private final RecoveryRow row;
        private final RecoverySettings settings;
        private final RunLog log;
        private Path directory;
        private String failedAt;

        Run(RecoveryRow row, RecoverySettings settings, RunLog log) {
            this.row = row;
            this.settings = settings;
            this.log = log;
        }

        void open(String failure) {
            failedAt = failure;
            List<String> command = new ArrayList<>(List.of(OPERATION, row.id()));
            command.addAll(settings.arguments());
            String runId = records.open(root.resolve(RUNS), settings.experiment(row), command, settings.variables());
            directory = root.resolve(RUNS).resolve(runId);
            createLogs();
            log.run(runId);
            log.line("Opened run " + runId + " with failed_at " + failedAt);
        }

        int recover() {
            return stack.bench(List.of("recovery", row.number(), directory.getFileName().toString(), failedAt));
        }

        Path directory() {
            return directory;
        }

        void close() {
            if (directory == null) {
                log.line("No run was opened");
                return;
            }
            stack.saveLogs(directory.resolve("logs"));
            records.close(directory, settings.variables());
            log.keepIn(directory.resolve("log.txt"));
        }

        private void createLogs() {
            try {
                Files.createDirectories(directory.resolve("logs"));
            } catch (IOException unwritable) {
                throw new UncheckedIOException(unwritable);
            }
        }
    }
}
