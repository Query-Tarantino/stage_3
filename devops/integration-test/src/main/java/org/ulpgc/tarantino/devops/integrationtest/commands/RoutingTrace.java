package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.ports.BackgroundTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.WorkerRoles;

import java.nio.file.Path;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Experiment {@code routing-trace} (SPEC §9, §12), as {@code scripts/bench/routing-trace.sh} ran it: design at
 * {@code W3} under an open-loop load, an instance that joins, one that leaves and recovers and one whose role moves,
 * each case traced by {@code bench trace}, which puts the run on one timeline once its manifest is closed.
 */
public final class RoutingTrace implements GroupExperiment {

    public static final String NAME = "routing-trace";
    private static final String CONFIGURATION = "W3";
    private static final int REPETITION = 1;
    private static final String CASE_TIMEOUT_SECONDS = "300";
    private static final int WORKER_PORT = 7000;
    private static final String JOINING = "n4";
    private static final String LEAVING = "n3";
    private static final String MOVING = "n2";
    private static final String WORKER = "worker";
    private static final List<String> ROLES_WITHOUT_QUERY = List.of("crawler", "indexer");
    private static final List<String> ROLES_ALL = List.of("crawler", "indexer", "query");
    private static final String PHASE_TIMEOUT = "TARANTINO_PHASE_TIMEOUT_SECONDS";
    private static final String DEFAULT_PHASE_TIMEOUT = "1800";

    private final GroupDeployment group;
    private final BenchTools tools;
    private final BackgroundTools background;
    private final WorkerRoles roles;
    private final Path root;
    private final Clock clock;

    public RoutingTrace(GroupDeployment group, BenchTools tools, BackgroundTools background, WorkerRoles roles, Path root, Clock clock) {
        this.group = group;
        this.tools = tools;
        this.background = background;
        this.roles = roles;
        this.root = root;
        this.clock = clock;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public DeploymentChoice choice(String design) {
        return new DeploymentChoice(design, CONFIGURATION, Map.of("TARANTINO_CANDIDATES", "mirror"));
    }

    @Override
    public List<String> plan(String design) {
        List<String> plan = new ArrayList<>(List.of(
                "H1: join_ready_seconds in local includes loading the whole index before /ready/query returns 200; in grid it stays below 5 s because the postings stay in the Hazelcast members",
                "H2: leave_propagation is bounded by TARANTINO_CHECK_SECONDS (2 s) plus the check's 1 s timeout plus one consul-template render; requests_failed_while_leaving stays near 0 because the gateway retries on another instance",
                "H3: recover_propagation matches join_propagation",
                "H4: the role move takes " + MOVING + "-w1 out of query_ready without stopping its process, and back in once it has the role query again"));
        if (design.equals("grid")) {
            plan.add("H5: in design grid, the join of " + JOINING + "-w1 and the leave of " + LEAVING + "-w1 start partition migrations, whose migration_seconds and migration_latency_p95 against the 30 s before are recorded");
        }
        plan.addAll(List.of(
                "Deploy: design " + design + " at " + CONFIGURATION + " with TARANTINO_CANDIDATES=mirror, so that " + JOINING + " runs no worker, and wait until the corpus is PUBLISHED",
                "Load: bench fault-load, TARANTINO_FAULT_RATE requests per second in an open loop to the gateway of n1, and bench health",
                "Each case waits until every instance is ready (bench ready) and records its instants with bench trace, once each, in this order:",
                "  join: deployment.process-start worker on " + JOINING + ", then /health and /ready/query of " + JOINING + "-w1",
                "  leave: deployment.process-kill worker on " + LEAVING + ", until /ready/query of " + LEAVING + "-w1 no longer answers 200",
                "  recover: deployment.process-start worker on " + LEAVING + ", as join",
                "  role_move: PUT /control/workers/" + MOVING + "-w1/roles without query, until Consul no longer reports it passing, then with the three roles, until /ready/query answers 200",
                "  then deployment.process-kill worker on " + JOINING + " back to " + CONFIGURATION + ", recorded and not counted",
                "Each join and recover closes once Consul reports the instance passing, each leave once it no longer does",
                "End, whatever happened: the load stops, monitor.collect, the run closed, and bench trace writes trace.csv, routing.csv and its measures in summary.csv"));
        return plan;
    }

    @Override
    public boolean measure(ExperimentRun run) throws InterruptedException {
        String timeout = run.environment().getOrDefault(PHASE_TIMEOUT, DEFAULT_PHASE_TIMEOUT);
        int books = WorkloadFiles.books(root.resolve(WorkloadFiles.CORPUS_SHA));
        if (tools.bench(List.of("wait", "PUBLISHED", String.valueOf(books), timeout), run.environment(), run.log()) != 0) {
            run.fail(NAME, "the corpus was not published within " + timeout + " s");
            return false;
        }
        String publicUrl = run.environment().getOrDefault("TARANTINO_PUBLIC_URL", "");
        run.log().line("Load at " + now() + ": the open-loop load to " + publicUrl + " and bench health");
        BackgroundTools.Running load = background.start(BackgroundTools.FAULT_LOAD, List.of(run.directory().toString(), publicUrl), run.environment(), run.log());
        BackgroundTools.Running health = background.start(BackgroundTools.HEALTH, List.of(run.directory().toString()), run.environment(), run.log());
        try {
            return new Cases(run, timeout).all();
        } finally {
            run.log().line("Cases done at " + now() + ": the load stops");
            load.stop();
            health.stop();
        }
    }

    @Override
    public boolean afterClose(ExperimentRun run) {
        run.log().line("End at " + now() + ": the logs are collected, the run closed, and bench trace puts it on one timeline");
        return tools.bench(List.of("trace", run.directory().toString(), run.design()), run.environment(), run.log()) == 0;
    }

    private String now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS).toString();
    }

    /** The five cases of one repetition, the first failure ending them as {@code fail} ended the script's. */
    private final class Cases {

        private final ExperimentRun run;
        private final String directory;
        private final String timeout;

        Cases(ExperimentRun run, String timeout) {
            this.run = run;
            this.directory = run.directory().toString();
            this.timeout = timeout;
        }

        boolean all() throws InterruptedException {
            return join("join", JOINING) && leave(true, LEAVING) && join("recover", LEAVING) && roleMove() && leave(false, JOINING);
        }

        private boolean join(String kind, String node) throws InterruptedException {
            if (!open(kind, true, node) || !process("deployment.process-start", node)) {
                return false;
            }
            awaitInstance("health");
            awaitInstance("ready");
            awaitInstance("passing");
            return close();
        }

        private boolean leave(boolean counted, String node) throws InterruptedException {
            if (!open("leave", counted, node) || !process("deployment.process-kill", node)) {
                return false;
            }
            awaitInstance("unready");
            awaitInstance("critical");
            return close();
        }

        private boolean roleMove() {
            String worker = MOVING + "-w1";
            if (!open("role_move", true, MOVING) || !assign(worker, ROLES_WITHOUT_QUERY, "the roles of " + worker + " could not be changed")) {
                return false;
            }
            awaitInstance("critical");
            if (!bench("bench trace could not record the second command", "trace", "rejoin", directory)
                    || !assign(worker, ROLES_ALL, "the roles of " + worker + " could not be given back")) {
                return false;
            }
            awaitInstance("ready");
            awaitInstance("passing");
            return close();
        }

        private boolean open(String kind, boolean counted, String node) {
            if (!bench("not every instance was ready within " + timeout + " s, so the next case cannot start",
                    "ready", run.environment().getOrDefault("TARANTINO_OPERATIONAL_URL", ""), timeout)) {
                return false;
            }
            run.log().line("Case " + kind + " of " + node + "-w1, repetition " + REPETITION + ", at " + now());
            String endpoint = group.nodeAddress(node).map(address -> address + ":" + WORKER_PORT).orElse("");
            return bench("bench trace could not open the case", "trace", "command", directory, kind, String.valueOf(REPETITION),
                    String.valueOf(counted), node + "-w1", endpoint);
        }

        private boolean process(String operation, String node) throws InterruptedException {
            if (group.onNodes(List.of(node), operation, List.of(WORKER), run.log()) == 0) {
                return true;
            }
            run.fail(NAME, operation + " " + WORKER + " on " + node + " failed");
            return false;
        }

        private boolean assign(String worker, List<String> workerRoles, String failure) {
            if (roles.assign(worker, workerRoles)) {
                return true;
            }
            run.fail(NAME, failure);
            return false;
        }

        private void awaitInstance(String state) {
            if (tools.bench(List.of("trace", "await", directory, state, CASE_TIMEOUT_SECONDS), run.environment(), run.log()) != 0) {
                run.log().line("The instance never became " + state + " at " + now());
            }
        }

        private boolean close() {
            return bench("bench trace could not close the case", "trace", "close", directory);
        }

        private boolean bench(String failure, String... arguments) {
            if (tools.bench(List.of(arguments), run.environment(), run.log()) == 0) {
                return true;
            }
            run.fail(NAME, failure);
            return false;
        }
    }
}
