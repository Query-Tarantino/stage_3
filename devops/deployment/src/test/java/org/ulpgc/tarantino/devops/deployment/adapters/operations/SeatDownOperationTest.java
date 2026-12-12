package org.ulpgc.tarantino.devops.deployment.adapters.operations;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.adapters.FileMachineStore;
import org.ulpgc.tarantino.devops.deployment.adapters.FileRegistryStore;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.HttpRegistryClient;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.HostedGroupRegistry;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DockerMode;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.ports.NodeEngine;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SeatDownOperationTest {

    private static final int COMPOSE_FAILED = 1;
    private static final List<String> DOWN_WITH_DATA = List.of("down", "--volumes", "--remove-orphans");

    @TempDir
    Path home;

    private final List<List<String>> commands = new ArrayList<>();
    private final List<String> lines = new ArrayList<>();
    private Enrollment enrollment;

    @BeforeEach
    void seatThisComputerOnN1() {
        FileMachineStore machines = new FileMachineStore(home);
        enrollment = new Enrollment(new LocalMachine(machines.identity(), "node-pc", "10.0.0.11"), 7071, machines,
                new HostedGroupRegistry(new FileRegistryStore(home)), new HttpRegistryClient(), Clock.systemUTC());
        enrollment.create("A");
        enrollment.claim(Seat.N1);
    }

    @Test
    void stopsTheNodeWithItsDataAndThenGivesTheSeatBack() throws Exception {
        int exit = new SeatDownOperation(enrollment, engine(true, 0)).run(List.of(), output());

        assertEquals(0, exit);
        assertEquals(List.of(DOWN_WITH_DATA), commands);
        assertEquals(Optional.empty(), mySeat());
    }

    @Test
    void keepsTheSeatWhenTheNodeCannotBeStopped() throws Exception {
        int exit = new SeatDownOperation(enrollment, engine(true, COMPOSE_FAILED)).run(List.of(), output());

        assertEquals(COMPOSE_FAILED, exit);
        assertEquals(Optional.of(Seat.N1), mySeat());
        assertEquals("docker compose down exited with 1: the seat is kept", lines.getLast());
    }

    @Test
    void givesTheSeatBackAtOnceWhenThisComputerRunsNoNode() throws Exception {
        int exit = new SeatDownOperation(enrollment, engine(false, 0)).run(List.of(), output());

        assertEquals(0, exit);
        assertEquals(List.of(), commands);
        assertEquals(Optional.empty(), mySeat());
    }

    private Optional<Seat> mySeat() {
        return enrollment.membership()
                .flatMap(membership -> membership.copy().member(enrollment.machine().machineId()))
                .map(Member::seat);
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

    private NodeEngine engine(boolean hasEnvironment, int composeExit) {
        return new NodeEngine() {
            @Override
            public DockerMode mode() {
                return DockerMode.ENGINE;
            }

            @Override
            public void environment(Map<String, String> variables) {
            }

            @Override
            public boolean hasEnvironment() {
                return hasEnvironment;
            }

            @Override
            public List<String> images(Consumer<String> lines) {
                return List.of();
            }

            @Override
            public boolean present(String image) {
                return true;
            }

            @Override
            public int pull(String image, Consumer<String> lines) {
                return 0;
            }

            @Override
            public int compose(List<String> arguments, Consumer<String> lines) {
                commands.add(arguments);
                return composeExit;
            }
        };
    }
}
