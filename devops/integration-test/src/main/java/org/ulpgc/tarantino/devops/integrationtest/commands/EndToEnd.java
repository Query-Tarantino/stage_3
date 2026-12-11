package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The end to end check of one design on the group, as {@code cluster/e2e.sh} ran it: a fresh deployment at {@code W4}
 * with tranche 1, then the steps of SPEC §2.4, each {@code PASS} or {@code FAIL} in the run's {@code log.txt}.
 */
public final class EndToEnd {

    public static final String OPERATION = "integration-test.e2e";
    public static final String CONFIGURATION = "W4";
    static final String CANDIDATES = "tranche1_ids.txt";
    static final String EXPECTED = "workload/expected/tranche1-queries.json";
    private static final String RUNS = "benchmarks/runs";
    private static final String PHASE_TIMEOUT = "TARANTINO_PHASE_TIMEOUT_SECONDS";
    private static final String DEFAULT_PHASE_TIMEOUT = "1800";
    private static final String PASS = "PASS";
    private static final String FAIL = "FAIL";
    private static final String OUTCOME_GAP = "  ";

    private final GroupDeployment group;
    private final BenchTools tools;
    private final RunRecords records;
    private final Path root;
    private final Clock clock;

    public EndToEnd(GroupDeployment group, BenchTools tools, RunRecords records, Path root, Clock clock) {
        this.group = group;
        this.tools = tools;
        this.records = records;
        this.root = root;
        this.clock = clock;
    }

    public int run(String design, OperationOutput output) throws InterruptedException {
        DeploymentChoice choice = new DeploymentChoice(design, CONFIGURATION, Map.of("TARANTINO_CANDIDATES", CANDIDATES));
        if (group.teardown(output) != 0) {
            output.line("deployment.teardown failed: the deployment may start over the old one's data");
        }
        String deployed = group.deploy(choice, output) == 0 ? PASS : FAIL;
        Map<String, String> environment = group.environment(choice);
        String runId = records.open(root.resolve(RUNS), "e2e-" + design, List.of(OPERATION, design), environment);
        Path runDirectory = root.resolve(RUNS).resolve(runId);
        RunLog log = new RunLog(output);
        log.run(runId);
        log.line(deployed + OUTCOME_GAP + "deploy " + design + " at " + CONFIGURATION
                + " with tranche 1, before the run opened, so its manifest records this deployment");
        if (deployed.equals(PASS)) {
            new Steps(log, environment, runDirectory).run();
        }
        if (group.collect(runDirectory, Optional.empty(), output) != 0) {
            output.line("monitor.collect did not copy every log");
        }
        records.close(runDirectory, environment);
        log.keepIn(runDirectory.resolve("log.txt"));
        List<String> outcomes = log.lines().stream().filter(line -> line.startsWith(PASS + OUTCOME_GAP) || line.startsWith(FAIL + OUTCOME_GAP)).toList();
        output.line("End to end on the lab, design " + design + ", run " + runId + ":");
        outcomes.forEach(output::line);
        return outcomes.stream().anyMatch(line -> line.startsWith(FAIL)) ? 1 : 0;
    }

    private int tranche1Books() {
        try (var lines = Files.lines(root.resolve("workload").resolve(CANDIDATES))) {
            return (int) lines.filter(line -> line.chars().anyMatch(Character::isDigit)).count();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    /** The steps after a deployment: the first two stop the rest when they fail, as {@code end_to_end_steps} did. */
    private final class Steps {

        private final RunLog log;
        private final Map<String, String> environment;
        private final Path runDirectory;

        Steps(RunLog log, Map<String, String> environment, Path runDirectory) {
            this.log = log;
            this.environment = environment;
            this.runDirectory = runDirectory;
        }

        void run() {
            String timeout = environment.getOrDefault(PHASE_TIMEOUT, DEFAULT_PHASE_TIMEOUT);
            int books = tranche1Books();
            String operational = environment.getOrDefault("TARANTINO_OPERATIONAL_URL", "");
            boolean ready = bench("the " + books + " books of tranche 1 PUBLISHED", List.of("wait", "PUBLISHED", String.valueOf(books), timeout))
                    && bench("every instance ready on one index version, and a safe grid", List.of("ready", operational, timeout));
            if (!ready) {
                return;
            }
            bench("what each worker holds", List.of("placement", runDirectory.toString(), "loaded"));
            checks("every instance and the gateway give the expected answers",
                    List.of("equivalence", root.resolve(EXPECTED).toString(), "--output", runDirectory.resolve("equivalence.json").toString()));
            bench("no book or batch lost between MongoDB, the documents and the index", List.of("integrity", runDirectory.toString()));
            checks("the API, its headers, the roles and ingestion through the gateway", List.of());
        }

        private boolean bench(String name, List<String> arguments) {
            log.line("=== " + name + " at " + clock.instant().truncatedTo(ChronoUnit.SECONDS));
            return outcome(name, tools.bench(arguments, environment, log));
        }

        private boolean checks(String name, List<String> arguments) {
            log.line("=== " + name + " at " + clock.instant().truncatedTo(ChronoUnit.SECONDS));
            return outcome(name, tools.checks(arguments, environment, log));
        }

        private boolean outcome(String name, int exit) {
            log.line((exit == 0 ? PASS : FAIL) + OUTCOME_GAP + name);
            return exit == 0;
        }
    }
}
