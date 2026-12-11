package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.BlockSettings;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.ComparisonExperiment;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.Trial;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.Recording;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * An experiment of block {@code comparison} on the group, as {@code scripts/bench/comparison-block.sh} ran it (SPEC §9):
 * its plan, then each trial from a fresh deployment through steps 1 to 6, then the run's summaries, all in one run.
 */
public final class ComparisonBlock {

    static final String CORPUS_SHA = "workload/corpus.sha256";
    static final String CORPUS_QUERIES = "workload/expected/corpus-queries.json";
    private static final String RUNS = "benchmarks/runs";
    private static final String CANDIDATES = "TARANTINO_CANDIDATES";
    private static final String MIRROR = "mirror";

    private final GroupDeployment group;
    private final BenchTools tools;
    private final RunRecords records;
    private final Path root;
    private final Clock clock;

    public ComparisonBlock(GroupDeployment group, BenchTools tools, RunRecords records, Path root, Clock clock) {
        this.group = group;
        this.tools = tools;
        this.records = records;
        this.root = root;
        this.clock = clock;
    }

    /** What {@code --dry-run} printed: the hypotheses, the search phases and every trial. */
    public List<String> plan(ComparisonExperiment experiment, BlockSettings settings) {
        List<String> plan = new ArrayList<>(experiment.hypotheses());
        if (experiment.searches()) {
            plan.add("Search phases: " + clientsList(settings) + " clients, half on the gateway of n1 and half on that of n2");
        }
        List<Trial> trials = experiment.trials(settings.repetitions());
        IntStream.range(0, trials.size()).forEach(index -> plan.add("Trial " + (index + 1) + ": " + trials.get(index).describe()));
        return plan;
    }

    public int run(ComparisonExperiment experiment, BlockSettings settings, List<String> command, OperationOutput output) throws InterruptedException {
        String runId = records.open(root.resolve(RUNS), experiment.name(), command, group.environment());
        Path runDirectory = root.resolve(RUNS).resolve(runId);
        RunLog log = new RunLog(output);
        log.run(runId);
        plan(experiment, settings).forEach(log::line);
        log.line("Corpus: deployment.seat-up checks every node's mirror against " + CORPUS_SHA + " each time a trial deploys");
        int failed = 0;
        for (Trial trial : experiment.trials(settings.repetitions())) {
            failed += new TrialRun(log, runDirectory, trial, settings).run() ? 0 : 1;
        }
        log.line("Run summaries at " + now() + ": ingestion and coordination of every trial");
        Map<String, String> environment = group.environment();
        if (tools.bench(List.of("ingest-throughput", runDirectory.toString()), environment, log) != 0) {
            log.line("bench ingest-throughput has no measures");
            failed++;
        }
        if (tools.bench(List.of("coordination", runDirectory.toString()), environment, log) != 0) {
            log.line("bench coordination wrote nothing");
            failed++;
        }
        records.close(runDirectory, environment);
        log.line("Done at " + now() + ": " + failed + " trials failed");
        log.keepIn(runDirectory.resolve("log.txt"));
        return failed == 0 ? 0 : 1;
    }

    private String now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private static String clientsList(BlockSettings settings) {
        return settings.clients().stream().map(String::valueOf).collect(Collectors.joining(" "));
    }

    private int corpusBooks() {
        try (var lines = Files.lines(root.resolve(CORPUS_SHA))) {
            return (int) lines.filter(line -> line.chars().anyMatch(Character::isDigit)).count();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    /** One trial, steps 1 to 6 of SPEC §9, its failures said as the script said them. */
    private final class TrialRun {

        private final RunLog log;
        private final Path runDirectory;
        private final String run;
        private final Trial trial;
        private final BlockSettings settings;
        private final DeploymentChoice choice;
        private final Map<String, String> environment;

        TrialRun(RunLog log, Path runDirectory, Trial trial, BlockSettings settings) {
            this.log = log;
            this.runDirectory = runDirectory;
            this.run = runDirectory.toString();
            this.trial = trial;
            this.settings = settings;
            Map<String, String> variants = new HashMap<>(trial.variants());
            variants.put(CANDIDATES, MIRROR);
            this.choice = new DeploymentChoice(trial.design(), trial.configuration(), variants);
            this.environment = group.environment(choice);
        }

        boolean run() throws InterruptedException {
            log.line("=== Trial " + trial.describe() + " at " + now() + " ===");
            log.line("Step 1 at " + now() + ": a fresh deployment, bench record and the empty placement");
            boolean deployed = group.teardown(log) == 0 && group.deploy(choice, log) == 0;
            boolean measured = deployed && recordedWhileMeasuring();
            if (!deployed) {
                say("the deployment failed, so it measures nothing");
                stepSix();
            }
            boolean collected = group.collect(runDirectory, Optional.of(trial.name()), log) == 0;
            if (!collected) {
                say("collect did not copy every log");
            }
            boolean summarised = !deployed || required(List.of("indexing", run, trial.name()), "bench indexing has no measures")
                    & required(List.of("copies", run, trial.name()), "bench copies has no measures")
                    & required(List.of("usage", run, trial.name()), "bench usage has no resource use");
            warn(List.of("manifest", "trial", run, trial.name()), "bench manifest trial failed");
            return deployed && measured && collected && summarised;
        }

        private boolean recordedWhileMeasuring() throws InterruptedException {
            Recording recording = group.record(runDirectory);
            try {
                warn(List.of("placement", run, "empty", trial.name()), "not every worker gave its empty placement");
                return measure();
            } finally {
                stepSix();
                int failedStreams = recording.stop();
                if (failedStreams > 0) {
                    say(failedStreams + " resource streams did not record to the end");
                }
            }
        }

        private void stepSix() {
            log.line("Step 6 at " + now() + ": bench record stops, the logs are collected, the indexing, the copies and the resource use measured and the trial recorded");
        }

        private boolean measure() {
            int books = corpusBooks();
            log.line("Step 2 at " + now() + ": the leader seeds the corpus; waiting for its " + books + " books to be PUBLISHED");
            if (!required(List.of("wait", "PUBLISHED", String.valueOf(books), settings.phaseTimeoutSeconds()),
                    "the corpus was not published within " + settings.phaseTimeoutSeconds() + " s")) {
                return false;
            }
            log.line("Step 3 at " + now() + ": every query instance ready on the index version, and in grid a safe cluster");
            if (!required(List.of("ready", environment.getOrDefault("TARANTINO_OPERATIONAL_URL", ""), settings.phaseTimeoutSeconds()),
                    "not ready within " + settings.phaseTimeoutSeconds() + " s")) {
                return false;
            }
            warn(List.of("placement", run, "loaded", trial.name()), "not every worker gave its loaded placement");
            log.line("Step 4 at " + now() + ": checks equivalence on every instance");
            Path equivalence = runDirectory.resolve("equivalence").resolve(trial.name() + ".json");
            createDirectory(equivalence.getParent());
            if (tools.checks(List.of("equivalence", root.resolve(CORPUS_QUERIES).toString(), "--output", equivalence.toString()), environment, log) != 0) {
                say("checks equivalence failed, so nothing is timed");
                return false;
            }
            return !trial.searches() || searchPhases();
        }

        private boolean searchPhases() {
            String gateways = String.join(",", group.loadGateways());
            for (int clients : settings.clients()) {
                log.line("Step 5 at " + now() + ": " + clients + " clients on " + gateways);
                if (!required(List.of("load", gateways, run, String.valueOf(clients), trial.name() + "-clients-" + clients),
                        "the phase of " + clients + " clients failed")) {
                    return false;
                }
            }
            return required(List.of("search-latency", run, trial.name()), "bench search-latency has no measures");
        }

        private boolean required(List<String> arguments, String failure) {
            if (tools.bench(arguments, environment, log) == 0) {
                return true;
            }
            say(failure);
            return false;
        }

        private void warn(List<String> arguments, String failure) {
            if (tools.bench(arguments, environment, log) != 0) {
                say(failure);
            }
        }

        private void say(String failure) {
            log.line("Trial " + trial.name() + ": " + failure);
        }

        private static void createDirectory(Path directory) {
            try {
                Files.createDirectories(directory);
            } catch (IOException unwritable) {
                throw new UncheckedIOException(unwritable);
            }
        }
    }
}
