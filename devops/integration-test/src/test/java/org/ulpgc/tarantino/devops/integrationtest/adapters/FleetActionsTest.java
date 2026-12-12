package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FleetActionsTest {

    private static final OperationName KILL_PROCESS = OperationName.parse("deployment.process-kill");
    private static final Group GROUP = new Group("group-a", "A", 1, "operator", "grid",
            List.of(node("n1", Seat.N1), node("n2", Seat.N2), node("n3", Seat.N3), node("n4", Seat.N4)));

    private final List<String> started = new CopyOnWriteArrayList<>();
    private final List<String> lines = new ArrayList<>();

    @Test
    void runsTheOperationOnEverySeatAtOnceAndCountsTheOnesThatFailed() throws Exception {
        CountDownLatch bothStarted = new CountDownLatch(2);

        int failed = FleetActions.together(new Fleet(bothStarted, "n4"), GROUP, List.of("n3", "n4"), KILL_PROCESS, List.of("worker"), lines::add);

        assertEquals(1, failed);
        assertEquals(List.of("n3 deployment.process-kill [worker]", "n4 deployment.process-kill [worker]"), started.stream().sorted().toList());
    }

    @Test
    void runsNothingWhenASeatIsNotANodeOfTheGroup() throws Exception {
        assertEquals(2, FleetActions.together(new Fleet(new CountDownLatch(0), ""), GROUP, List.of("n3", "n6"), KILL_PROCESS, List.of(), lines::add));
        assertTrue(started.isEmpty());
        assertEquals("Not every one of n3 n6 is a node seat of the group", lines.getLast());
    }

    private static Member node(String hostname, Seat seat) {
        return new Member(hostname, hostname, "10.0.0." + (seat.ordinal() + 1), Instant.EPOCH, seat, SeatState.RUNNING, List.of());
    }

    private final class Fleet implements NodeFleet {

        private final CountDownLatch together;
        private final String failing;

        Fleet(CountDownLatch together, String failing) {
            this.together = together;
            this.failing = failing;
        }

        @Override
        public String start(Member node, String groupId, OperationName operation, List<String> arguments) {
            started.add(node.seat().id() + " " + operation + " " + arguments);
            together.countDown();
            return node.seat().id();
        }

        @Override
        public int await(Member node, String jobId, Consumer<String> lines) throws InterruptedException {
            assertTrue(together.await(5, TimeUnit.SECONDS), "the other seat never started");
            return jobId.equals(failing) ? 1 : 0;
        }

        @Override
        public void stop(Member node, String jobId) {
        }
    }
}
