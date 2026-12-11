package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.model.fault.FaultScenario;
import org.ulpgc.tarantino.devops.integrationtest.ports.BackgroundTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.Ingestion;
import org.ulpgc.tarantino.devops.integrationtest.ports.Recording;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * A fault scenario of SPEC §8.3 on the group, as {@code scripts/chaos/lib.sh} ran it: each run from a healthy baseline,
 * under load and with work in flight, through the fault, the restore and the recovery to its checks.
 */
public final class FaultRun {

    static final String TRANCHE_2 = "workload/tranche2_ids.txt";
    private static final String RUNS = "benchmarks/runs";
    private static final String TRANCHE_1_CANDIDATES = "tranche1_ids.txt";
    private static final String TRANCHE_1_QUERIES = "workload/expected/tranche1-queries.json";
    private static final String CORPUS_QUERIES = "workload/expected/corpus-queries.json";
    private static final int TRANCHE_1_BOOKS = 2000;
    private static final int BOOKS_BEFORE_FAULT = 200;
    private static final String FAULT_SECONDS = "TARANTINO_FAULT_SECONDS";
    private static final String DEFAULT_FAULT_SECONDS = "120";
    private static final String PHASE_TIMEOUT = "TARANTINO_PHASE_TIMEOUT_SECONDS";
    private static final String DEFAULT_PHASE_TIMEOUT = "1800";

    private final GroupDeployment group;
    private final BenchTools tools;
    private final BackgroundTools background;
    private final Ingestion ingestion;
    private final RunRecords records;
    private final Path root;
    private final Clock clock;

    public FaultRun(GroupDeployment group, BenchTools tools, BackgroundTools background, Ingestion ingestion, RunRecords records, Path root, Clock clock) {
        this.group = group;
        this.tools = tools;
        this.background = background;
        this.ingestion = ingestion;
        this.records = records;
        this.root = root;
        this.clock = clock;
    }

    /** What {@code --dry-run} printed: the row, the expected behaviour and bounds, and the eight steps. */
    public List<String> plan(FaultScenario scenario, String design) {
        List<String> plan = new ArrayList<>(expectations(scenario, design));
        String nodes = String.join(" ", scenario.stoppedNodes());
        String arguments = scenario.operationArguments().stream().map(argument -> " " + argument).reduce("", String::concat);
        plan.addAll(List.of(
                "Step 1: deployment.teardown, deployment.deploy " + design + " " + scenario.configuration() + " TARANTINO_CANDIDATES=" + TRANCHE_1_CANDIDATES
                        + "; wait for the 2,000 books PUBLISHED and every alive worker with the role query ready on one index version; checks equivalence "
                        + TRANCHE_1_QUERIES + " and bench integrity, or the run stops and does not count",
                "Step 2: bench fault-load, TARANTINO_FAULT_RATE requests per second in an open loop to the gateway of n1, one in five a probe of workload/expected/probes.json, with bench health and monitor.node-samples on every node",
                "Step 3: POST /ingest/{book_id} for the 800 books of " + TRANCHE_2 + "; once " + BOOKS_BEFORE_FAULT + " are PUBLISHED, bench held into held.json, then failed_at and "
                        + scenario.kind().fault() + arguments + " on " + nodes + " at once",
                "Step 4: the nodes stay stopped together for TARANTINO_FAULT_SECONDS",
                "Step 5: restored_at and " + scenario.kind().restore() + arguments + " on " + nodes + " at once",
                "Step 6: wait for the declared recovery condition: both tranches PUBLISHED, every alive worker with the role query ready on the index version of GET /index/status, under_replicated 0, and 30 s of ended load without a failure or a timeout",
                "Step 7: the load, bench health and the node samples stop, then bench integrity, checks equivalence " + CORPUS_QUERIES + " on every instance, and placement/<worker>-recovered.json",
                "Step 8: monitor.collect <run dir>, bench integrity <run dir> work adds the work checks to integrity.json, bench availability <run dir> into timeline.csv and summary.csv, and bench usage <run dir> adds each node's resource use per period"));
        return plan;
    }

    /** Each repetition in its own run; 1 when one of them did not count or never restored its nodes. */
    public int run(FaultScenario scenario, String design, List<Integer> repetitions, List<String> command, OperationOutput output) throws InterruptedException {
        int failed = 0;
        for (int repetition : repetitions) {
            failed += new Repetition(scenario, design, repetition, command, output).run() ? 0 : 1;
        }
        return failed == 0 ? 0 : 1;
    }

    private static List<String> expectations(FaultScenario scenario, String design) {
        return List.of(scenario.row(), "Expected behaviour in design " + design + " (SPEC 8.3): " + scenario.behaviour().get(design),
                "Bounds with cluster/timing.env: " + scenario.bounds().get(design));
    }

    private String now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS).toString();
    }

    private List<String> tranche2() {
        try (Stream<String> lines = Files.lines(root.resolve(TRANCHE_2))) {
            return lines.map(String::strip).filter(line -> !line.isEmpty()).toList();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    /** One run of the scenario, its steps said as {@code lib.sh} said them. */
    private final class Repetition {

        private final FaultScenario scenario;
        private final String design;
        private final DeploymentChoice choice;
        private final Map<String, String> environment;
        private final RunLog log;
        private final Path directory;
        private final String run;

        Repetition(FaultScenario scenario, String design, int repetition, List<String> command, OperationOutput output) {
            this.scenario = scenario;
            this.design = design;
            this.choice = new DeploymentChoice(design, scenario.configuration(), Map.of("TARANTINO_CANDIDATES", TRANCHE_1_CANDIDATES));
            this.environment = group.environment(choice);
            String runId = records.open(root.resolve(RUNS), scenario.name() + "-" + design + "-r" + repetition, command, environment);
            this.log = new RunLog(output);
            this.directory = root.resolve(RUNS).resolve(runId);
            this.run = directory.toString();
            log.run(runId);
            log.line("Opened run " + runId + " for " + scenario.name() + " in design " + design + ", run " + repetition + " of " + scenario.runsPerDesign());
        }

        boolean run() throws InterruptedException {
            try {
                expectations(scenario, design).forEach(log::line);
                if (!bench(Stream.concat(Stream.of("fault", run, "start", scenario.name(), design, scenario.configuration(), scenario.kind().label(),
                        scenario.toleranceWord()), scenario.stoppedNodes().stream()).toList()) || !healthyBaseline()) {
                    log.line("Step 1: the baseline is not healthy, so " + run + " stops here and does not count");
                    group.collect(directory, Optional.empty(), log);
                    return false;
                }
                boolean restored = faultUnderLoad();
                collect();
                return restored;
            } finally {
                records.close(directory, environment);
                log.keepIn(directory.resolve("log.txt"));
            }
        }

        private boolean healthyBaseline() throws InterruptedException {
            log.line("Step 1 at " + now() + ": a fresh deployment of design " + design + " at " + scenario.configuration() + " with tranche 1");
            Path equivalence = directory.resolve("equivalence").resolve("baseline.json");
            return group.teardown(log) == 0 && group.deploy(choice, log) == 0 && bench(List.of("fault", run, "baseline"))
                    && checks(List.of("equivalence", root.resolve(TRANCHE_1_QUERIES).toString(), "--output", equivalence.toString()))
                    && bench(List.of("integrity", run)) && bench(List.of("placement", run, "baseline"));
        }

        private boolean faultUnderLoad() throws InterruptedException {
            String operational = environment.getOrDefault("TARANTINO_OPERATIONAL_URL", "");
            log.line("Step 2 at " + now() + ": the open-loop load to " + environment.get("TARANTINO_PUBLIC_URL") + ", bench health and the node samples");
            BackgroundTools.Running load = background.start(BackgroundTools.FAULT_LOAD, List.of(run, environment.getOrDefault("TARANTINO_PUBLIC_URL", "")), environment, log);
            BackgroundTools.Running health = background.start(BackgroundTools.HEALTH, List.of(run), environment, log);
            Recording recording = group.record(directory);
            BackgroundTools.Running ingest = null;
            boolean restored = false;
            try {
                log.line("Step 3 at " + now() + ": tranche 2 one book after another");
                ingest = ingestion.submit(operational, tranche2());
                if (inFlight(operational)) {
                    restored = failAndRestore();
                } else {
                    log.line("Step 3: the work in flight was not reached, so no fault was injected");
                }
            } finally {
                log.line("Step 7 at " + now() + ": the load, bench health and the node samples stop, then integrity, equivalence on every instance and the placement");
                stopAll(ingest, load, health, recording);
            }
            finalChecks();
            return restored;
        }

        private boolean inFlight(String operational) {
            String timeout = environment.getOrDefault(PHASE_TIMEOUT, DEFAULT_PHASE_TIMEOUT);
            return bench(List.of("wait", "PUBLISHED", String.valueOf(TRANCHE_1_BOOKS + BOOKS_BEFORE_FAULT), timeout))
                    && bench(Stream.concat(Stream.of("held", run, operational), scenario.stoppedNodes().stream()).toList())
                    && bench(List.of("fault", run, "failed"));
        }

        private boolean failAndRestore() throws InterruptedException {
            onStoppedNodes(scenario.kind().fault());
            long seconds = Long.parseLong(environment.getOrDefault(FAULT_SECONDS, DEFAULT_FAULT_SECONDS));
            log.line("Step 4 at " + now() + ": " + String.join(" ", scenario.stoppedNodes()) + " stay down together for " + seconds + " s");
            Thread.sleep(Duration.ofSeconds(seconds));
            log.line("Step 5 at " + now() + ": the restore");
            bench(List.of("fault", run, "restored"));
            boolean restored = onStoppedNodes(scenario.kind().restore()) == 0;
            log.line("Step 6 at " + now() + ": waiting for the declared recovery condition");
            if (!bench(List.of("fault", run, "recovered"))) {
                log.line("Step 6: the recovery condition never held within " + environment.getOrDefault(PHASE_TIMEOUT, DEFAULT_PHASE_TIMEOUT)
                        + " s, so recovered_at stays null");
            }
            return restored;
        }

        private int onStoppedNodes(String operation) throws InterruptedException {
            int failed = group.onNodes(scenario.stoppedNodes(), operation, scenario.operationArguments(), log);
            if (failed > 0) {
                log.line(operation + " failed on " + failed + " of " + String.join(" ", scenario.stoppedNodes()));
            }
            return failed;
        }

        private void stopAll(BackgroundTools.Running ingest, BackgroundTools.Running load, BackgroundTools.Running health, Recording recording)
                throws InterruptedException {
            if (ingest != null) {
                ingest.stop();
            }
            if (load.stop() != 0) {
                log.line("Step 7: bench fault-load ended with an error while stopping");
            }
            if (health.stop() != 0) {
                log.line("Step 7: bench health ended with an error while stopping");
            }
            int failedStreams = recording.stop();
            if (failedStreams > 0) {
                log.line("Step 7: " + failedStreams + " resource streams did not record to the end");
            }
        }

        private void finalChecks() {
            if (!bench(List.of("integrity", run))) {
                log.line("Step 7: bench integrity found data loss, a result of this run");
            }
            Path equivalence = directory.resolve("equivalence").resolve("recovered.json");
            if (!checks(List.of("equivalence", root.resolve(CORPUS_QUERIES).toString(), "--output", equivalence.toString()))) {
                log.line("Step 7: checks equivalence failed, a result of this run");
            }
            if (!bench(List.of("placement", run, "recovered"))) {
                log.line("Step 7: not every worker gave its placement");
            }
        }

        private void collect() throws InterruptedException {
            log.line("Step 8 at " + now() + ": the run is collected");
            if (group.collect(directory, Optional.empty(), log) != 0) {
                log.line("Step 8: monitor.collect did not copy every log");
            }
            if (!bench(List.of("integrity", run, "work"))) {
                log.line("Step 8: bench integrity work found data loss, a result of this run");
            }
            if (!bench(List.of("availability", run))) {
                log.line("Step 8: bench availability refused the run: the load did not stop cleanly");
            }
            if (!bench(List.of("usage", run))) {
                log.line("Step 8: bench usage found no resource use of this run");
            }
        }

        private boolean bench(List<String> arguments) {
            return tools.bench(arguments, environment, log) == 0;
        }

        private boolean checks(List<String> arguments) {
            try {
                Files.createDirectories(directory.resolve("equivalence"));
            } catch (IOException unwritable) {
                throw new UncheckedIOException(unwritable);
            }
            return tools.checks(arguments, environment, log) == 0;
        }
    }
}
