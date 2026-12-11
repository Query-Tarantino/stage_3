package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.model.campaign.CampaignPlan;
import org.ulpgc.tarantino.devops.integrationtest.model.campaign.CampaignSelection;
import org.ulpgc.tarantino.devops.integrationtest.model.campaign.CampaignStep;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.Checkout;
import org.ulpgc.tarantino.devops.integrationtest.ports.CourseClient;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.LabSession;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The campaign of SPEC §9, as {@code scripts/bench/all.sh} ran it: its refusals, read-only and the same on a dry run,
 * then every step in one run whose {@code runs.txt} has each step, its exit code and its run folders.
 */
public final class Campaign {

    public static final String OPERATION = "integration-test.campaign";
    private static final String RUNS = "benchmarks/runs";
    private static final String RUNS_HEADER = "step\texit_code\truns";
    private static final String REPETITIONS = "TARANTINO_REPETITIONS";
    private static final String DEFAULT_REPETITIONS = "3";
    private static final Set<String> ALLOWED_VARIABLES = Set.of(REPETITIONS, "TARANTINO_HOME", "TARANTINO_DESKTOP_PORT", "TARANTINO_PEER_PORT",
            "TARANTINO_DISCOVERY_PORT", "TARANTINO_LAN_ADDRESS");
    private static final String VARIABLE_PREFIX = "TARANTINO_";
    private static final int MAX_NODES = 6;
    private static final int SHORT_COMMIT = 7;
    private static final int WRONG_USAGE = 2;
    private static final OperationOutput QUIET = new OperationOutput() {
        @Override
        public void line(String text) {
        }

        @Override
        public void run(String runId) {
        }
    };

    private final Function<String, Optional<Operation>> operations;
    private final BenchTools tools;
    private final RunRecords records;
    private final Checkout checkout;
    private final LabSession session;
    private final GroupDeployment group;
    private final CourseClient courseClient;
    private final Path root;
    private final Map<String, String> processEnvironment;

    public Campaign(Function<String, Optional<Operation>> operations, BenchTools tools, RunRecords records, Checkout checkout, LabSession session,
                    GroupDeployment group, CourseClient courseClient, Path root, Map<String, String> processEnvironment) {
        this.operations = operations;
        this.tools = tools;
        this.records = records;
        this.checkout = checkout;
        this.session = session;
        this.group = group;
        this.courseClient = courseClient;
        this.root = root;
        this.processEnvironment = Map.copyOf(processEnvironment);
    }

    public int run(CampaignSelection selection, List<String> command, OperationOutput output) throws InterruptedException {
        String repetitions = processEnvironment.getOrDefault(REPETITIONS, DEFAULT_REPETITIONS);
        if (!CampaignPlan.OFFICIAL_REPETITIONS.stream().map(String::valueOf).toList().contains(repetitions)) {
            output.line(REPETITIONS + " must be one of " + CampaignPlan.OFFICIAL_REPETITIONS.stream().map(String::valueOf).collect(Collectors.joining(" "))
                    + " (SPEC 9), not " + repetitions);
            return WRONG_USAGE;
        }
        int nodes = nodes();
        List<CampaignStep> steps = CampaignPlan.steps(selection, Integer.parseInt(repetitions), nodes);
        if (selection.dryRun()) {
            steps.forEach(step -> output.line(step.text()));
            output.line("Cut to fit the lab's timetable (SPEC 9): " + CampaignPlan.CUTS);
        }
        List<String> refusals = refusals(selection, steps, nodes);
        if (!refusals.isEmpty()) {
            output.line("Not starting the campaign:");
            refusals.forEach(reason -> output.line("  - " + reason));
            return 1;
        }
        return selection.dryRun() ? 0 : runSteps(steps, command, output);
    }

    private int nodes() {
        return (int) IntStream.rangeClosed(1, MAX_NODES).filter(seat -> group.nodeAddress("n" + seat).isPresent()).count();
    }

    private List<String> refusals(CampaignSelection selection, List<CampaignStep> steps, int nodes) throws InterruptedException {
        List<String> refusals = new ArrayList<>();
        String commit = checkout.commit();
        String shortCommit = commit.substring(0, SHORT_COMMIT);
        boolean sessionAtCommit = session.labNetworkRunId().map(runId -> commit.startsWith(runId.substring(runId.lastIndexOf('-') + 1))).orElse(false);
        if (!sessionAtCommit) {
            refusals.add("the session of this operator machine was not started at " + shortCommit);
        }
        refusals.addAll(checkout.refusals());
        String overrides = processEnvironment.keySet().stream().filter(name -> name.startsWith(VARIABLE_PREFIX))
                .filter(name -> !ALLOWED_VARIABLES.contains(name)).sorted().collect(Collectors.joining(" "));
        if (!overrides.isEmpty()) {
            refusals.add("the operator machine exports " + overrides + "; unset them");
        }
        refusals.addAll(CampaignPlan.filterRefusals(selection, steps));
        if (steps.stream().anyMatch(step -> step.script().equals(CampaignPlan.COURSE_CLIENT))) {
            courseClientRefusal(selection).ifPresent(refusals::add);
            courseClient.missingImage().ifPresent(image -> refusals.add("this machine lacks " + image));
        }
        if (selection.block().filter("six"::equals).isPresent() && nodes < CampaignPlan.SIX_NODES) {
            refusals.add("block six needs a group with " + CampaignPlan.SIX_NODES + " nodes");
        }
        return refusals;
    }

    private Optional<String> courseClientRefusal(CampaignSelection selection) throws InterruptedException {
        if (selection.courseClient().isEmpty()) {
            return Optional.of("block behaviour needs --course-client <path to load-test.jar>");
        }
        RunLog said = new RunLog(QUIET);
        if (operation("integration-test." + CampaignPlan.COURSE_CLIENT,
                List.of(CampaignSelection.DESIGNS.getFirst(), selection.courseClient().get(), "--dry-run"), said) == 0) {
            return Optional.empty();
        }
        return Optional.of(said.lines().getLast().replaceFirst("^" + CampaignPlan.COURSE_CLIENT + ": ", ""));
    }

    private int runSteps(List<CampaignStep> steps, List<String> command, OperationOutput output) throws InterruptedException {
        String runId = records.open(root.resolve(RUNS), "campaign", command, group.environment());
        Path directory = root.resolve(RUNS).resolve(runId);
        RunLog log = new RunLog(output);
        log.run(runId);
        Path runsFile = directory.resolve("runs.txt");
        append(runsFile, RUNS_HEADER);
        int failed = 0;
        try {
            for (CampaignStep step : steps) {
                failed += runStep(step, runsFile, log) == 0 ? 0 : 1;
            }
        } finally {
            records.close(directory, group.environment());
            log.line("Campaign " + runId + ": " + steps.size() + " steps, " + failed + " failed; see " + root.relativize(runsFile));
            log.keepIn(directory.resolve("log.txt"));
        }
        return failed == 0 ? 0 : 1;
    }

    private int runStep(CampaignStep step, Path runsFile, RunLog log) throws InterruptedException {
        log.line("=== " + step.text());
        if (step instanceof CampaignStep.Skipped) {
            append(runsFile, step.text() + "\t-\t-");
            return 0;
        }
        Set<String> before = runs();
        int exit = switch (step) {
            case CampaignStep.Operation operation -> operation(operation.name(), operation.arguments(), log);
            case CampaignStep.FaultSummary summary -> tools.bench(Stream.concat(Stream.of("fault-summary"), faultRuns(summary).stream()).toList(),
                    group.environment(), log);
            case CampaignStep.Skipped skipped -> 0;
        };
        String newRuns = runs().stream().filter(run -> !before.contains(run)).sorted().collect(Collectors.joining(","));
        append(runsFile, step.text() + "\t" + exit + "\t" + (newRuns.isEmpty() ? "-" : newRuns));
        return exit;
    }

    /** Its exit code; one that failed with an exception is a failed step, as a script that failed was. */
    private int operation(String name, List<String> arguments, OperationOutput output) throws InterruptedException {
        Operation operation = operations.apply(name).orElseThrow(() -> new IllegalStateException("No operation " + name));
        try {
            return operation.run(arguments, output);
        } catch (InterruptedException stopped) {
            throw stopped;
        } catch (Exception failure) {
            output.line(name + " failed: " + failure.getMessage());
            return 1;
        }
    }

    private List<String> faultRuns(CampaignStep.FaultSummary summary) {
        Pattern ofTheDesign = Pattern.compile(".*-(" + String.join("|", CampaignPlan.SUMMARISED_SCENARIOS) + ")-" + summary.designName() + "-r[0-9]+-([0-9a-f]+)$");
        String commit = checkout.commit();
        return runs().stream().sorted().filter(run -> {
            Matcher matched = ofTheDesign.matcher(run);
            if (!matched.matches()) {
                return false;
            }
            return summary.everyCommit() ? checkout.sharesCode(matched.group(2)) : commit.startsWith(matched.group(2));
        }).map(run -> root.resolve(RUNS).resolve(run).toString()).toList();
    }

    private Set<String> runs() {
        Path runs = root.resolve(RUNS);
        if (!Files.isDirectory(runs)) {
            return Set.of();
        }
        try (Stream<Path> listed = Files.list(runs)) {
            return listed.map(run -> run.getFileName().toString()).collect(Collectors.toSet());
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private static void append(Path file, String line) {
        try {
            Files.writeString(file, line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }
}
