package org.ulpgc.tarantino.devops.deployment.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.adapters.FileDeploymentRecord;
import org.ulpgc.tarantino.devops.deployment.adapters.FileMachineStore;
import org.ulpgc.tarantino.devops.deployment.adapters.FileRegistryStore;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.HttpRegistryClient;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentInputs;
import org.ulpgc.tarantino.devops.deployment.model.deploy.NodeAddress;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterWorker;
import org.ulpgc.tarantino.devops.deployment.ports.DeploymentSource;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DeployGroupTest {

    private static final List<Seat> NODES = List.of(Seat.N1, Seat.N2, Seat.N3, Seat.N4);

    @TempDir
    Path home;

    private final List<String> started = new CopyOnWriteArrayList<>();
    private final List<String> lines = new CopyOnWriteArrayList<>();

    @Test
    void writesTheDesignTearsEveryNodeDownThenBringsThemUpAndWaitsForEveryWorker() throws Exception {
        Enrollment operator = groupOfFive();

        int exit = deployGroup(operator, Seat.values().length).deploy(new DeploymentChoice("grid", "W4"), output());

        assertEquals(0, exit);
        assertEquals("grid", operator.refresh().orElseThrow().design());
        assertEquals(8, started.size());
        assertTrue(started.subList(0, 4).stream().allMatch(start -> start.endsWith("deployment.node-teardown []")), started.toString());
        assertTrue(started.subList(4, 8).stream().allMatch(start -> start.endsWith("deployment.seat-up [grid, W4]")), started.toString());
        assertEquals("grid W4 is deployed: n1-w1 n2-w1 n3-w1 n4-w1", lines.getLast());
    }

    @Test
    void bringsEverySeatUpWithTheVariantsOfTheDeploymentAndKeepsThemForTheTools() throws Exception {
        DeploymentChoice tranche = DeploymentChoice.given(List.of("local", "W4", "TARANTINO_CANDIDATES=tranche1_ids.txt")).orElseThrow();

        int exit = deployGroup(groupOfFive(), Seat.values().length).deploy(tranche, output());

        assertEquals(0, exit);
        assertTrue(started.subList(4, 8).stream().allMatch(start -> start.endsWith("deployment.seat-up [local, W4, TARANTINO_CANDIDATES=tranche1_ids.txt]")),
                started.toString());
        assertEquals(Optional.of(tranche), new FileDeploymentRecord(home).last());
    }

    @Test
    void failsWhenANodeCannotComeUpAndNeverClaimsTheGroupIsDeployed() throws Exception {
        Enrollment operator = groupOfFive();

        int exit = deployGroup(operator, 3).deploy(new DeploymentChoice("local", "W4"), output());

        assertEquals(1, exit);
        assertTrue(lines.contains("deployment.seat-up on n3 exited with 1"), lines.toString());
        assertTrue(lines.stream().noneMatch(line -> line.contains("is deployed")));
    }

    @Test
    void refusesToDeployWithoutN3AndStillLetsTheOperatorTearDown() throws Exception {
        Enrollment operator = groupOfFive();
        String groupId = operator.membership().orElseThrow().groupId();
        new HostedGroupRegistry(new FileRegistryStore(home)).release(groupId, "pc-2", "key-2");
        DeployGroup deploy = deployGroup(operator, Seat.values().length);

        assertThrows(IllegalStateException.class, () -> deploy.deploy(new DeploymentChoice("grid", "W2"), output()));
        assertTrue(started.isEmpty());
        assertEquals(0, deploy.teardown(output()));
        assertEquals(3, started.size());
    }

    private DeployGroup deployGroup(Enrollment operator, int failingFromSeat) {
        NodeFleet fleet = new NodeFleet() {
            @Override
            public String start(Member node, String groupId, OperationName operation, List<String> arguments) {
                started.add(node.seat().id() + " " + operation + " " + arguments);
                return operation + " " + node.seat().ordinal();
            }

            @Override
            public int await(Member node, String jobId, Consumer<String> log) {
                log.accept("job " + jobId);
                return jobId.startsWith("deployment.seat-up") && node.seat().ordinal() >= failingFromSeat ? 1 : 0;
            }

            @Override
            public void stop(Member node, String jobId) {
                throw new AssertionError("Deploying stops no job");
            }
        };
        List<ClusterWorker> alive = NODES.stream().map(seat -> new ClusterWorker(seat.id() + "-w1", seat.id(), "10.0.0.1", 7000, true, List.of(), List.of(), 1)).toList();
        return new DeployGroup(operator, fleet, new FourByOneSource(), new FileDeploymentRecord(home), () -> alive, Duration.ofSeconds(2), Duration.ofMillis(10));
    }

    private Enrollment groupOfFive() {
        HostedGroupRegistry registry = new HostedGroupRegistry(new FileRegistryStore(home));
        FileMachineStore machines = new FileMachineStore(home);
        Enrollment operator = new Enrollment(new LocalMachine(machines.identity(), "operator", "10.0.0.10"), 7071, machines, registry,
                new HttpRegistryClient(), Clock.systemUTC());
        String groupId = operator.create("A").groupId();
        operator.claim(Seat.OPERATOR);
        Stream.iterate(0, index -> index + 1).limit(NODES.size()).forEach(index -> {
            String machineId = "pc-" + index;
            registry.join(groupId, Member.joined(machineId, machineId, "10.0.0." + (index + 1), Instant.now()), "key-" + index);
            registry.claim(groupId, machineId, "key-" + index, NODES.get(index));
        });
        return operator;
    }

    private static final class FourByOneSource implements DeploymentSource {
        @Override
        public DeploymentInputs inputs(DeploymentChoice choice, List<NodeAddress> nodes) {
            return new DeploymentInputs(choice.design(), choice.configuration(), Map.of(PlanDeployment.WORKER_NODES, "4", PlanDeployment.WORKERS_PER_NODE, "1"),
                    List.of(), choice.variants(), "tag", nodes);
        }

        @Override
        public String corpusImage() {
            return "corpus";
        }
    }

    private OperationOutput output() {
        return new OperationOutput() {
            @Override
            public void line(String text) {
                lines.add(text);
            }

            @Override
            public void run(String runId) {
            }
        };
    }
}
