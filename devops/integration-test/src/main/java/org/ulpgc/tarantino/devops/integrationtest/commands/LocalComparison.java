package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.ports.CorpusMirror;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.LocalComparisonPlan;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.LocalComparisonPlan.LocalTrial;
import org.ulpgc.tarantino.devops.integrationtest.ports.BackgroundTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.LocalStack;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;

/**
 * {@code integration-test.local-comparison}, which replaces {@code scripts/bench/local-comparison.sh} (SPEC §9): each
 * repetition one run whose trials start the development stack afresh, wait for the corpus, check the equivalence,
 * load the gateway and collect the logs, with {@code bench stats} recording this computer for the whole run.
 */
public final class LocalComparison {

    private static final String RUNS = "benchmarks/runs";
    private static final String NODE = "local";
    private static final String CORPUS_QUERIES = "workload/expected/corpus-queries.json";
    private static final String PUBLIC_URL = "http://gateway";
    private static final String OPERATIONAL_URL = "http://gateway:8081";
    private static final List<String> LOGGED_SERVICES = List.of("worker", "control", "gateway");

    private final LocalStack stack;
    private final CorpusMirror mirror;
    private final BenchTools tools;
    private final BackgroundTools background;
    private final RunRecords records;
    private final Path root;

    public LocalComparison(LocalStack stack, CorpusMirror mirror, BenchTools tools, BackgroundTools background, RunRecords records, Path root) {
        this.stack = stack;
        this.mirror = mirror;
        this.tools = tools;
        this.background = background;
        this.records = records;
        this.root = root;
    }

    public int run(LocalComparisonPlan plan, boolean dryRun, List<String> command, Map<String, String> environment, OperationOutput output)
            throws InterruptedException {
        if (dryRun) {
            plan.describe(WorkloadFiles.books(root.resolve(WorkloadFiles.CORPUS_SHA))).forEach(output::line);
            return 0;
        }
        List<String> refusals = refusals();
        if (!refusals.isEmpty()) {
            refusals.forEach(reason -> output.line(LocalComparisonPlan.NAME + ": " + reason));
            return 1;
        }
        if (stack.build(output) != 0) {
            output.line(LocalComparisonPlan.NAME + ": the development stack did not build");
            return 1;
        }
        int failed = 0;
        for (int repetition : plan.settings().repetitions()) {
            failed += measureRepetition(plan, repetition, command, environment, output);
        }
        output.line("Then compare every repetition: integration-test.bench comparison " + RUNS + "/<run of each repetition>...");
        return failed == 0 ? 0 : 1;
    }

    private List<String> refusals() {
        if (!stack.fromSource()) {
            return List.of("it builds the development stack from source, so it runs from a clone after mvn -DskipTests package, not from a package");
        }
        List<String> others = stack.otherContainers();
        if (!others.isEmpty()) {
            return List.of("other containers run on this computer, " + String.join(" ", others) + ": bench stats would count them as processes of the stack");
        }
        List<String> problems = mirror.problems();
        return problems.isEmpty() ? List.of() : List.of("benchmarks/mirror does not match workload/corpus.sha256: " + String.join(", ", problems));
    }

    private int measureRepetition(LocalComparisonPlan plan, int repetition, List<String> command, Map<String, String> environment, OperationOutput output)
            throws InterruptedException {
        String runId = records.open(root.resolve(RUNS), LocalComparisonPlan.NAME, command, environment);
        String runDirectory = RUNS + "/" + runId;
        RunLog log = new RunLog(output);
        log.run(runId);
        log.line("Opened run " + runId + ": repetition " + repetition + " of " + plan.settings().repetitions().size());
        LocalComparisonPlan.HYPOTHESES.forEach(log::line);
        BackgroundTools.Running stats = background.start(BackgroundTools.STATS, List.of(root.resolve(runDirectory).resolve("nodes").resolve(NODE).toString()),
                environment, log);
        int failed = 0;
        try {
            for (LocalTrial trial : plan.trials(repetition)) {
                failed += new TrialRun(plan, runDirectory, trial, environment, log).run() ? 0 : 1;
            }
            log.line("Done: " + failed + " trials failed");
        } finally {
            stats.stop();
            finish(plan, repetition, runDirectory, environment, log);
            log.keepIn(root.resolve(runDirectory).resolve("log.txt"));
        }
        return failed;
    }

    private void finish(LocalComparisonPlan plan, int repetition, String runDirectory, Map<String, String> environment, RunLog log) {
        moveHostCsv(root.resolve(runDirectory));
        plan.trials(repetition).forEach(trial -> {
            if (stack.bench(List.of("usage", runDirectory, trial.name()), log) != 0) {
                log.line("Trial " + trial.name() + ": bench usage has no measures");
            }
        });
        records.close(root.resolve(runDirectory), environment);
        stack.remove();
    }

    private static void createDirectories(Path directory) {
        try {
            Files.createDirectories(directory);
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }

    private static void moveHostCsv(Path run) {
        Path hostCsv = run.resolve("nodes").resolve(NODE).resolve("host.csv");
        try {
            if (Files.exists(hostCsv)) {
                Files.move(hostCsv, run.resolve("host.csv"), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException unmovable) {
            throw new UncheckedIOException(unmovable);
        }
    }

    /** The six steps of one trial, as {@code run_trial} ran them. */
    private final class TrialRun {

        private final LocalComparisonPlan plan;
        private final String runDirectory;
        private final LocalTrial trial;
        private final Map<String, String> environment;
        private final RunLog log;

        TrialRun(LocalComparisonPlan plan, String runDirectory, LocalTrial trial, Map<String, String> environment, RunLog log) {
            this.plan = plan;
            this.runDirectory = runDirectory;
            this.trial = trial;
            this.environment = environment;
            this.log = log;
        }

        boolean run() {
            log.line("=== Trial " + trial.name() + ": design " + trial.design() + " with " + trial.processes() + " worker processes ===");
            log.line("Step 1: a fresh stack");
            boolean measured = stack.freshStart(trial.design(), trial.processes(), log) == 0 ? measure() : said("the stack did not start, so it measures nothing");
            log.line("Step 6: the logs are collected, the indexing measured and the trial recorded");
            LOGGED_SERVICES.forEach(service -> stack.logs(service, root.resolve(runDirectory).resolve("logs").resolve(trial.name()).resolve(NODE).resolve(service + ".log")));
            boolean indexed = stack.bench(List.of("indexing", runDirectory, trial.name()), log) == 0 || said("bench indexing has no measures");
            if (tools.bench(List.of("manifest", "trial", root.resolve(runDirectory).toString(), trial.name()), environment, log) != 0) {
                said("bench manifest trial failed");
            }
            return measured && indexed;
        }

        private boolean measure() {
            String timeout = plan.settings().phaseTimeoutSeconds();
            log.line("Step 2: waiting for the corpus to be PUBLISHED");
            if (stack.bench(List.of("wait", "PUBLISHED", String.valueOf(WorkloadFiles.books(root.resolve(WorkloadFiles.CORPUS_SHA))), timeout), log) != 0) {
                return said("the corpus was not published");
            }
            log.line("Step 3: every instance ready on one index version, and in grid a safe cluster");
            if (stack.bench(List.of("ready", OPERATIONAL_URL, timeout), log) != 0) {
                return said("not ready");
            }
            log.line("Step 4: checks equivalence on every instance and the gateway");
            createDirectories(root.resolve(runDirectory).resolve("equivalence"));
            if (stack.checks(List.of("equivalence", CORPUS_QUERIES, "--output", runDirectory + "/equivalence/" + trial.name() + ".json"), log) != 0) {
                return said("checks equivalence failed, so nothing is timed");
            }
            for (int clients : plan.settings().clients()) {
                log.line("Step 5: " + clients + " clients on " + PUBLIC_URL);
                if (stack.bench(List.of("load", PUBLIC_URL, runDirectory, String.valueOf(clients), trial.name() + "-clients-" + clients), log) != 0) {
                    return said("the phase of " + clients + " clients failed");
                }
            }
            if (stack.bench(List.of("search-latency", runDirectory, trial.name()), log) != 0) {
                said("bench search-latency has no measures");
            }
            return true;
        }

        private boolean said(String failure) {
            log.line("Trial " + trial.name() + ": " + failure);
            return false;
        }
    }
}
