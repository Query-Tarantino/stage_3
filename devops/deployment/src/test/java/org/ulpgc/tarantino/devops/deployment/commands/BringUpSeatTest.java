package org.ulpgc.tarantino.devops.deployment.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentInputs;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DockerMode;
import org.ulpgc.tarantino.devops.deployment.model.deploy.NodeAddress;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.deployment.ports.CorpusMirror;
import org.ulpgc.tarantino.devops.deployment.ports.DeploymentSource;
import org.ulpgc.tarantino.devops.deployment.ports.NodeEngine;
import org.ulpgc.tarantino.devops.deployment.ports.QuorumProbe;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BringUpSeatTest {

    private static final DeploymentChoice W4_LOCAL = new DeploymentChoice("local", "W4");

    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");

    private final List<String> composed = new ArrayList<>();
    private final List<String> pulled = new ArrayList<>();
    private Map<String, String> written = Map.of();
    private final BringUpSeat bringUp = new BringUpSeat(new PlanDeployment(), new W4Source(), new RecordingEngine(), new MatchingMirror(), new ReadyQuorum());

    @Test
    void waitsWithoutTouchingDockerWhileAServerSeatIsEmpty() throws InterruptedException {
        Group group = group(Seat.N1, Seat.N2, Seat.N4);

        assertEquals(SeatState.WAITING_QUORUM, bringUp.run(group, "pc-n1", W4_LOCAL, output()));
        assertEquals(List.of(), composed);
    }

    @Test
    void startsN1InTheOrderOfDeployShAndInitiatesTheReplicaSet() throws InterruptedException {
        SeatState state = bringUp.run(group(Seat.N1, Seat.N2, Seat.N3, Seat.N4), "pc-n1", W4_LOCAL, output());

        assertEquals(SeatState.RUNNING, state);
        assertEquals(List.of("config --images", "up --detach --wait --wait-timeout 600 mongo",
                "exec -T -e TARANTINO_ACCEPT_ELECTED_PRIMARY=true mongo mongosh --quiet --file /etc/tarantino/mongo/init-replica-set.js",
                "up --detach consul", "up --detach control", "up --detach --wait --wait-timeout 600 worker", "up --detach gateway"), composed);
        assertEquals(List.of("querytarantino/tarantino-worker:0123456789abcdef0123456789abcdef01234567"), pulled);
        assertEquals("mongo,consul-server,control,gateway,worker", written.get(PlanDeployment.PROFILES));
    }

    @Test
    void startsOnlyConsulAndTheWorkerOnN4() throws InterruptedException {
        SeatState state = bringUp.run(group(Seat.N1, Seat.N2, Seat.N3, Seat.N4), "pc-n4", W4_LOCAL, output());

        assertEquals(SeatState.RUNNING, state);
        assertEquals(List.of("config --images", "up --detach consul", "up --detach --wait --wait-timeout 600 worker"), composed);
        assertEquals("client", written.get("CONSUL_ROLE"));
    }

    private static Group group(Seat... seats) {
        Group group = Group.created("6f1c1a7e-0000-4000-8000-000000000001", "A", Member.joined("pc-operator", "pc-operator", "10.0.0.10", NOW));
        for (Seat seat : seats) {
            String machineId = "pc-" + seat.id();
            group = group.withMember(Member.joined(machineId, machineId, "10.0.0.1" + seat.ordinal(), NOW)).changing(machineId, member -> member.seated(seat));
        }
        return group;
    }

    private static OperationOutput output() {
        return new OperationOutput() {
            @Override
            public void line(String text) {
            }

            @Override
            public void run(String runId) {
            }
        };
    }

    private static final class W4Source implements DeploymentSource {
        @Override
        public DeploymentInputs inputs(DeploymentChoice choice, List<NodeAddress> nodes) {
            return new DeploymentInputs(choice.design(), choice.configuration(), Map.of(PlanDeployment.WORKER_NODES, "4", PlanDeployment.WORKERS_PER_NODE, "1"),
                    List.of(), choice.variants(), "0123456789abcdef0123456789abcdef01234567", nodes);
        }

        @Override
        public String corpusImage() {
            return "querytarantino/tarantino-corpus:000000000000";
        }
    }

    private final class RecordingEngine implements NodeEngine {
        @Override
        public DockerMode mode() {
            return DockerMode.DESKTOP;
        }

        @Override
        public void environment(Map<String, String> variables) {
            written = variables;
        }

        @Override
        public boolean hasEnvironment() {
            return !written.isEmpty();
        }

        @Override
        public List<String> images(Consumer<String> lines) {
            composed.add("config --images");
            return List.of("mongo:7.0.48", "querytarantino/tarantino-worker:" + written.get("IMAGE_TAG"));
        }

        @Override
        public boolean present(String image) {
            return image.startsWith("mongo");
        }

        @Override
        public int pull(String image, Consumer<String> lines) {
            pulled.add(image);
            return 0;
        }

        @Override
        public int compose(List<String> arguments, Consumer<String> lines) {
            composed.add(String.join(" ", arguments));
            return 0;
        }
    }

    private static final class MatchingMirror implements CorpusMirror {
        @Override
        public List<String> problems() {
            return List.of();
        }

        @Override
        public int fill(Consumer<String> lines) {
            return 0;
        }
    }

    private static final class ReadyQuorum implements QuorumProbe {
        @Override
        public boolean answers(String host, int port) {
            return true;
        }

        @Override
        public boolean consulHasLeader(List<String> servers) {
            return true;
        }

        @Override
        public boolean mongoHasPrimary(String uri) {
            return true;
        }
    }
}
