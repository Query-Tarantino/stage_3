package org.ulpgc.tarantino.devops.deployment.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.deployment.model.deploy.NodeAddress;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.deployment.ports.CorpusMirror;
import org.ulpgc.tarantino.devops.deployment.ports.DeploymentSource;
import org.ulpgc.tarantino.devops.deployment.ports.NodeEngine;
import org.ulpgc.tarantino.devops.deployment.ports.QuorumProbe;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * Brings up the processes of this computer's seat in the order of SPEC §2.4: its images and mirror, MongoDB, the
 * replica set from {@code n1} once the three {@code mongo} answer, Consul, and once the group has a Consul leader and
 * a MongoDB primary, {@code control}, the workers and the gateway (SPEC §14.3).
 */
public final class BringUpSeat {

    private static final int MONGO_PORT = 27017;
    private static final Duration QUORUM_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration POLL = Duration.ofSeconds(2);
    private static final String INIT_REPLICA_SET = "/etc/tarantino/mongo/init-replica-set.js";

    private final PlanDeployment planner;
    private final DeploymentSource source;
    private final NodeEngine engine;
    private final CorpusMirror mirror;
    private final QuorumProbe probe;

    public BringUpSeat(PlanDeployment planner, DeploymentSource source, NodeEngine engine, CorpusMirror mirror, QuorumProbe probe) {
        this.planner = planner;
        this.source = source;
        this.engine = engine;
        this.mirror = mirror;
        this.probe = probe;
    }

    /** {@code WAITING_QUORUM} while a server seat is empty, then {@code RUNNING} or {@code FAILED}. */
    public SeatState run(Group group, String machineId, DeploymentChoice choice, OperationOutput output) throws InterruptedException {
        Member me = group.member(machineId).filter(member -> member.seat() != null && member.seat().node())
                .orElseThrow(() -> new IllegalStateException("This computer holds no node seat of group " + group.name()));
        if (!group.missingQuorum().isEmpty()) {
            output.line("Waiting for " + group.missingQuorum().stream().map(Seat::id).toList() + " to complete the quorum");
            return SeatState.WAITING_QUORUM;
        }
        List<NodeAddress> nodes = group.nodes().stream().map(member -> new NodeAddress(member.seat().id(), member.address())).toList();
        Map<String, String> environment = planner.plan(source.inputs(choice.design(), choice.configuration(), nodes)).get(me.seat().id());
        engine.environment(environment);
        output.line("Node " + me.seat().id() + " of group " + group.name() + " runs " + environment.get(PlanDeployment.PROFILES)
                + " of " + choice.design() + " " + choice.configuration() + " on Docker " + engine.mode());
        List<String> profiles = List.of(environment.get(PlanDeployment.PROFILES).split(","));
        List<String> servers = nodes.subList(0, PlanDeployment.SERVER_COUNT).stream().map(NodeAddress::address).toList();
        boolean started = images(output)
                && mirror(output)
                && (!profiles.contains("mongo") || up(output, true, "mongo"))
                && (me.seat() != Seat.N1 || replicaSet(servers, output))
                && up(output, false, "consul")
                && waited(output, "a Consul leader", () -> probe.consulHasLeader(servers))
                && waited(output, "a MongoDB primary", () -> probe.mongoHasPrimary(environment.get("TARANTINO_MONGO_URI")))
                && (!profiles.contains("control") || up(output, false, "control"))
                && workers(profiles, output)
                && (!profiles.contains("gateway") || up(output, false, "gateway"));
        return started ? SeatState.RUNNING : SeatState.FAILED;
    }

    private boolean images(OperationOutput output) {
        return engine.images(output::line).stream().filter(image -> !engine.present(image)).allMatch(image -> {
            output.line("Pulling " + image);
            return engine.pull(image, output::line) == 0 || failed(output, "Cannot pull " + image);
        });
    }

    private boolean mirror(OperationOutput output) {
        output.line("Checking the corpus mirror");
        if (mirror.problems().isEmpty()) {
            return true;
        }
        output.line("Filling the corpus mirror");
        if (mirror.fill(output::line) != 0) {
            return failed(output, "Cannot fill the corpus mirror");
        }
        List<String> problems = mirror.problems();
        problems.forEach(output::line);
        return problems.isEmpty() || failed(output, "The corpus mirror does not match workload/corpus.sha256");
    }

    private boolean replicaSet(List<String> servers, OperationOutput output) throws InterruptedException {
        if (!waited(output, "the three mongo", () -> servers.stream().allMatch(server -> probe.answers(server, MONGO_PORT)))) {
            return false;
        }
        int exit = engine.compose(List.of("exec", "-T", "-e", "TARANTINO_ACCEPT_ELECTED_PRIMARY=true", "mongo",
                "mongosh", "--quiet", "--file", INIT_REPLICA_SET), output::line);
        return exit == 0 || failed(output, "init-replica-set.js failed with " + exit);
    }

    private boolean workers(List<String> profiles, OperationOutput output) {
        String[] workers = profiles.stream().filter(profile -> profile.startsWith("worker")).toArray(String[]::new);
        return workers.length == 0 || up(output, true, workers);
    }

    private boolean up(OperationOutput output, boolean wait, String... services) {
        output.line("Starting " + String.join(", ", services));
        List<String> waiting = wait ? List.of("--wait", "--wait-timeout", String.valueOf(QUORUM_TIMEOUT.toSeconds())) : List.of();
        List<String> arguments = Stream.of(List.of("up", "--detach"), waiting, List.of(services)).flatMap(List::stream).toList();
        int exit = engine.compose(arguments, output::line);
        return exit == 0 || failed(output, String.join(", ", services) + " did not start: docker compose exited with " + exit);
    }

    private boolean waited(OperationOutput output, String what, BooleanSupplier condition) throws InterruptedException {
        output.line("Waiting for " + what);
        long deadline = System.nanoTime() + QUORUM_TIMEOUT.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                return failed(output, "No " + what + " within " + QUORUM_TIMEOUT.toMinutes() + " min");
            }
            Thread.sleep(POLL);
        }
        return true;
    }

    private static boolean failed(OperationOutput output, String reason) {
        output.line(reason);
        return false;
    }
}
