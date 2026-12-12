package org.ulpgc.tarantino.frontend.adapters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.adapters.FileJobStore;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.core.commands.OperationCatalog;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.adapters.FileMachineStore;
import org.ulpgc.tarantino.devops.deployment.adapters.FileRegistryStore;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.SeatUpOperation;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.HttpRegistryClient;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.GroupRoles;
import org.ulpgc.tarantino.devops.deployment.commands.HostedGroupRegistry;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterRoles;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterWorker;
import org.ulpgc.tarantino.devops.deployment.ports.ControlClient;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeatKeeperTest {

    private static final Duration WAIT = Duration.ofSeconds(8);
    private static final Duration POLL = Duration.ofMillis(50);
    private static final int PEER_PORT = 7071;
    private static final List<String> ACTIVE_ON_N1 = List.of("crawler", "query");

    @TempDir
    Path home;

    private FileJobStore jobs;

    @Test
    void bringsUpAJustClaimedNodeSeat() throws InterruptedException {
        Enrollment enrollment = enrollment();
        enrollment.create("A");
        enrollment.claim(Seat.N1);

        try (SeatKeeper keeper = keeper(enrollment, List.of()).start()) {
            assertTrue(within(() -> !seatUpsOf("A").isEmpty()));
        }
    }

    @Test
    void tellsItsGroupTheRolesItsWorkersHaveActiveOnceItsSeatRuns() throws InterruptedException {
        Enrollment enrollment = enrollment();
        enrollment.create("A");
        enrollment.claim(Seat.N1);
        enrollment.report(SeatState.RUNNING, List.of());
        List<ClusterWorker> workers = List.of(
                new ClusterWorker("n1-w1", "n1", "10.0.0.11", 7000, true, ACTIVE_ON_N1, ACTIVE_ON_N1, 1),
                new ClusterWorker("n2-w1", "n2", "10.0.0.12", 7000, true, List.of("indexer"), List.of("indexer"), 1));

        try (SeatKeeper keeper = keeper(enrollment, workers).start()) {
            assertTrue(within(() -> ACTIVE_ON_N1.equals(myRoles(enrollment))));
        }

        assertEquals(List.of(), jobs.all());
    }

    private Enrollment enrollment() {
        FileMachineStore machines = new FileMachineStore(home);
        return new Enrollment(new LocalMachine(machines.identity(), "node-pc", "10.0.0.11"), PEER_PORT, machines,
                new HostedGroupRegistry(new FileRegistryStore(home)), new HttpRegistryClient(), Clock.systemUTC());
    }

    private SeatKeeper keeper(Enrollment enrollment, List<ClusterWorker> workers) {
        jobs = new FileJobStore(home.resolve("desktop"));
        JobRunner runner = new JobRunner(new OperationCatalog(List.of(new SeatUp())), jobs, Clock.systemUTC());
        return new SeatKeeper(enrollment, runner, new GroupRoles(enrollment, new FixedControl(workers)));
    }

    private List<Job> seatUpsOf(String group) {
        return jobs.all().stream()
                .filter(job -> job.operation().equals(SeatUpOperation.NAME.toString()) && job.group().equals(group))
                .toList();
    }

    private static List<String> myRoles(Enrollment enrollment) {
        return enrollment.membership()
                .flatMap(membership -> membership.copy().member(enrollment.machine().machineId()))
                .map(Member::roles)
                .orElse(List.of());
    }

    private static boolean within(Supplier<Boolean> condition) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (!condition.get() && Instant.now().isBefore(deadline)) {
            Thread.sleep(POLL);
        }
        return condition.get();
    }

    /** A seat-up that brings nothing up: the job the keeper starts is what the tests look at. */
    private static final class SeatUp implements Operation {

        @Override
        public OperationName name() {
            return SeatUpOperation.NAME;
        }

        @Override
        public String usage() {
            return name().toString();
        }

        @Override
        public boolean changesDeployment() {
            return true;
        }

        @Override
        public int run(List<String> arguments, OperationOutput output) {
            return 0;
        }
    }

    /** The control API of a group whose workers are always the given ones. */
    private record FixedControl(List<ClusterWorker> workers) implements ControlClient {

        @Override
        public ClusterRoles roles(List<String> gateways, String mongoUri) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ClusterWorker> workers(List<String> gateways) {
            return workers;
        }

        @Override
        public ClusterWorker assign(List<String> gateways, String workerId, List<String> roles) {
            throw new UnsupportedOperationException();
        }
    }
}
