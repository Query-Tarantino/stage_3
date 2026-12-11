package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.bench.network.LabNodes;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.Requirements;
import org.ulpgc.tarantino.devops.integrationtest.model.session.NodeDescription;
import org.ulpgc.tarantino.devops.integrationtest.model.session.SessionChecks;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.LabSession;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;
import org.ulpgc.tarantino.devops.integrationtest.ports.SessionRuns;

import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

/**
 * {@code integration-test.session-start} and {@code session-end}, which replace {@code cluster/session.sh} (SPEC §2.4):
 * the checks of every node seat from its {@code deployment.node-facts}, the inventory, {@code session.env} and the
 * {@code lab-network} run; and at the end the teardown, the archive of the runs and their branch.
 */
public final class LabSessions {

    private static final String RUNS = "benchmarks/runs";
    private static final int FIRST_NODES = 4;
    private static final int MAX_NODES = 6;
    private static final DateTimeFormatter SESSION_ID = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final GroupDeployment group;
    private final LabNodes nodes;
    private final BenchTools tools;
    private final RunRecords records;
    private final LabSession session;
    private final SessionRuns sessionRuns;
    private final Requirements requirements;
    private final Path root;
    private final Clock clock;

    public LabSessions(GroupDeployment group, LabNodes nodes, BenchTools tools, RunRecords records, LabSession session, SessionRuns sessionRuns,
                       Requirements requirements, Path root, Clock clock) {
        this.group = group;
        this.nodes = nodes;
        this.tools = tools;
        this.records = records;
        this.session = session;
        this.sessionRuns = sessionRuns;
        this.requirements = requirements;
        this.root = root;
        this.clock = clock;
    }

    public int start(List<String> command, OperationOutput output) {
        List<String> seats = IntStream.rangeClosed(1, MAX_NODES).mapToObj(seat -> "n" + seat).filter(seat -> group.nodeAddress(seat).isPresent()).toList();
        if (!firstSeats(seats)) {
            output.line("A session needs computers in seats n1 to n" + FIRST_NODES + "; the group has " + (seats.isEmpty() ? "none" : String.join(" ", seats)));
            return 1;
        }
        List<NodeDescription> described = seats.stream().map(seat -> NodeDescription.parse(seat, nodes.facts(seat))).toList();
        List<String> problems = SessionChecks.problems(described, requirements);
        if (!problems.isEmpty()) {
            output.line("Not starting the session: give these seats to other computers of the lab");
            problems.forEach(problem -> output.line("  - " + problem));
            return 1;
        }
        String sessionId = SESSION_ID.format(clock.instant());
        session.begin(sessionId, described.getFirst().rootless(), described.stream()
                .map(node -> new LabSession.InventoryNode(node.seat(), group.nodeAddress(node.seat()).orElseThrow(), node.lanInterface().orElseThrow())).toList());
        return measureNetwork(sessionId, seats, command, output);
    }

    /** {@code n1} to {@code n4} at least, and no seat after a free one. */
    private static boolean firstSeats(List<String> seats) {
        return seats.size() >= FIRST_NODES && IntStream.range(0, seats.size()).allMatch(index -> seats.get(index).equals("n" + (index + 1)));
    }

    private int measureNetwork(String sessionId, List<String> seats, List<String> command, OperationOutput output) {
        String runId = records.open(root.resolve(RUNS), "lab-network", command, group.environment());
        output.run(runId);
        session.labNetwork(runId);
        Path directory = root.resolve(RUNS).resolve(runId);
        int measured;
        try {
            measured = tools.bench(List.of("network", directory.toString()), group.environment(), output);
        } finally {
            records.close(directory, group.environment());
        }
        output.line(measured == 0 ? "Session " + sessionId + " is ready on " + String.join(" ", seats)
                : "Session " + sessionId + " started, but its lab-network run measured some pairs badly: see " + root.relativize(directory));
        return measured;
    }

    public int end(String name, String email, OperationOutput output) throws InterruptedException {
        Optional<String> sessionId = session.sessionId();
        if (sessionId.isEmpty()) {
            output.line("No session was started on this computer");
            return 1;
        }
        int tornDown = group.teardown(output);
        output.line("Archived the runs in " + sessionRuns.archive(sessionId.get()) + ": copy it to a USB drive and the team's Drive today");
        Optional<String> branch = sessionRuns.branch(sessionId.get(), name, email, output::line);
        if (branch.isEmpty()) {
            output.line("This package has no git: unzip the archive into benchmarks/runs of a clone at its commit, commit it on runs/"
                    + sessionId.get() + " and open a pull request to dev");
        }
        session.end();
        return tornDown;
    }
}
