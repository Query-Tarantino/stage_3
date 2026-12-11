package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Experiment {@code role-rotation} (SPEC §9), as {@code scripts/bench/role-rotation.sh} ran it: design at {@code W4}
 * with no candidates, four rounds of {@code bench role-rotation}, then {@code bench matrix} on the collected logs.
 */
public final class RoleRotation implements GroupExperiment {

    public static final String NAME = "role-rotation";
    private static final String CONFIGURATION = "W4";
    private static final List<String> NODES = List.of("n1", "n2", "n3", "n4");
    private static final List<String> ASSIGNMENTS = List.of("[crawler]", "[indexer]", "[query]", "[]");
    private static final int BOOKS_PER_ROUND = 100;
    private static final int SEARCHES_PER_ROUND = 100;

    private final BenchTools tools;
    private final Clock clock;

    public RoleRotation(BenchTools tools, Clock clock) {
        this.tools = tools;
        this.clock = clock;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public DeploymentChoice choice(String design) {
        return new DeploymentChoice(design, CONFIGURATION, Map.of("TARANTINO_CANDIDATES", "none"));
    }

    @Override
    public List<String> plan(String design) {
        List<String> plan = new ArrayList<>(hypotheses(design));
        plan.add("Deploy: design " + design + " at " + CONFIGURATION + " with TARANTINO_CANDIDATES=none, and an empty list of roles for every worker");
        IntStream.range(0, ASSIGNMENTS.size()).forEach(round -> plan.addAll(round(round)));
        plan.add("Then: bench matrix into matrix.csv, which fails on an empty cell, and the supporting infrastructure apart, from manifest.json");
        return plan;
    }

    @Override
    public boolean measure(ExperimentRun run) {
        if (!bench(run, "role-rotation", "clear")) {
            run.fail(NAME, "not every worker got an empty list of roles");
            return false;
        }
        for (int round = 0; round < ASSIGNMENTS.size(); round++) {
            round(round).forEach(run.log()::line);
            run.log().line("Round " + round + " starts at " + clock.instant().truncatedTo(ChronoUnit.SECONDS));
            if (!bench(run, "role-rotation", String.valueOf(round))) {
                run.fail(NAME, "round " + round + " failed");
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean afterCollect(ExperimentRun run) {
        return bench(run, "matrix", run.directory().toString());
    }

    private boolean bench(ExperimentRun run, String tool, String argument) {
        return tools.bench(List.of(tool, argument), run.environment(), run.log()) == 0;
    }

    private static List<String> round(int round) {
        int firstBook = BOOKS_PER_ROUND * round + 1;
        List<String> lines = new ArrayList<>(IntStream.range(0, NODES.size())
                .mapToObj(index -> "Round " + round + ": " + NODES.get(index) + "-w1 gets " + ASSIGNMENTS.get((index + round) % ASSIGNMENTS.size())).toList());
        lines.add("Round " + round + ": once every worker reports it in roles_active, POST /ingest/{book_id} for books " + firstBook + " to "
                + (firstBook + BOOKS_PER_ROUND - 1) + " of workload/tranche1_ids.txt, wait until they are PUBLISHED, then " + SEARCHES_PER_ROUND
                + " searches of workload/queries.txt with X-Tarantino-Trace: 1 through the gateway of n1");
        return lines;
    }

    private static List<String> hypotheses(String design) {
        List<String> hypotheses = new ArrayList<>(List.of(
                "H1: matrix.csv has no empty cell: each of the 4 workers has an ingestion, an indexing and a search, 12 cells, each with its evidence_id, its instant and the log file and line where it is",
                "H2: after each PUT /control/workers/{worker_id}/roles, the worker reports the new list in roles_active within 4 s, two beats of TARANTINO_WORKER_HEARTBEAT_SECONDS, without a restart: its started_at in GET /control/workers is the same in all four rounds",
                "H3: in each round all the work of a task is its assignee's: one worker downloads the " + BOOKS_PER_ROUND + " books, one publishes every one of their batches and one answers the "
                        + SEARCHES_PER_ROUND + " searches, and the other three count 0 for that task"));
        if (design.equals("local")) {
            hypotheses.add("H4: each round publishes its " + BOOKS_PER_ROUND + " books in under 30 s: one crawler with its download threads, and one indexer whose batches close on the 5 s TARANTINO_BATCH_TIMEOUT_SECONDS of cluster/timing.env, since "
                    + BOOKS_PER_ROUND + " books are fewer than 250");
        } else {
            hypotheses.add("H4: each round publishes its " + BOOKS_PER_ROUND + " books in under 30 s, as in local");
            hypotheses.add("H5: in every round the task lines of the traced searches name all four workers, the one with no role included: every worker is a Hazelcast data member whatever its roles (SPEC 13.3), so it owns about a quarter of the terms and runs their TermPostingsTask");
        }
        return hypotheses;
    }
}
