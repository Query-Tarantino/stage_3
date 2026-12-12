package org.ulpgc.tarantino.devops.deployment.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.deployment.adapters.FileRegistryStore;
import org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException;
import org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException.Reason;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HostedGroupRegistryTest {

    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");

    @TempDir
    Path home;

    @Test
    void createsAGroupWhoseCreatorHasNoSeatYet() {
        Group group = registry().create("A", member("pc-1"), "key-1");

        assertEquals("A", group.name());
        assertEquals(1, group.members().size());
        assertNull(group.members().getFirst().seat());
        assertEquals(SeatState.PENDING, group.members().getFirst().seatState());
    }

    @Test
    void givesASeatToExactlyOneOfManyComputersThatClaimItAtOnce() throws Exception {
        HostedGroupRegistry registry = registry();
        Group group = registry.create("A", member("pc-0"), "key-0");
        IntStream.range(1, Group.CAPACITY).forEach(index -> registry.join(group.groupId(), member("pc-" + index), "key-" + index));
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Reason>> claims = IntStream.range(0, Group.CAPACITY).<Callable<Reason>>mapToObj(index -> () -> {
            start.await();
            try {
                registry.claim(group.groupId(), "pc-" + index, "key-" + index, Seat.N1);
                return null;
            } catch (EnrollmentException refused) {
                return refused.reason();
            }
        }).toList();

        List<Reason> outcomes;
        try (ExecutorService threads = Executors.newFixedThreadPool(Group.CAPACITY)) {
            List<Future<Reason>> futures = claims.stream().map(threads::submit).toList();
            start.countDown();
            outcomes = futures.stream().map(HostedGroupRegistryTest::outcome).toList();
        }

        assertEquals(1, outcomes.stream().filter(outcome -> outcome == null).count());
        assertEquals(Group.CAPACITY - 1, outcomes.stream().filter(outcome -> outcome == Reason.SEAT_TAKEN).count());
        assertEquals(1, registry.group().orElseThrow().members().stream().filter(member -> member.holds(Seat.N1)).count());
    }

    @Test
    void recognisesAComputerThatJoinsAgainAndKeepsItsSeat() {
        HostedGroupRegistry registry = registry();
        Group group = registry.create("B", member("pc-1"), "key-1");
        registry.join(group.groupId(), member("pc-2"), "key-2");
        registry.claim(group.groupId(), "pc-2", "key-2", Seat.N3);

        Group again = new HostedGroupRegistry(new FileRegistryStore(home)).join(group.groupId(),
                Member.joined("pc-2", "pc-2", "10.0.0.99", NOW), "key-2");

        assertEquals(2, again.members().size());
        assertEquals(Seat.N3, again.member("pc-2").orElseThrow().seat());
        assertEquals("10.0.0.99", again.member("pc-2").orElseThrow().address());
    }

    @Test
    void refusesAWrongKeyASecondSeatAndASixthComputer() {
        HostedGroupRegistry registry = registry();
        Group group = registry.create("A", member("pc-0"), "key-0");
        registry.claim(group.groupId(), "pc-0", "key-0", Seat.OPERATOR);
        IntStream.range(1, Group.CAPACITY).forEach(index -> registry.join(group.groupId(), member("pc-" + index), "key-" + index));

        assertEquals(Reason.NOT_A_MEMBER, refused(() -> registry.claim(group.groupId(), "pc-1", "wrong", Seat.N1)));
        assertEquals(Reason.SEAT_TAKEN, refused(() -> registry.claim(group.groupId(), "pc-0", "key-0", Seat.N2)));
        assertEquals(Reason.GROUP_FULL, refused(() -> registry.join(group.groupId(), member("pc-6"), "key-6")));
    }

    @Test
    void refusesAMissingKeyAndAComputerItDoesNotKnow() {
        HostedGroupRegistry registry = registry();
        Group group = registry.create("A", member("pc-0"), "key-0");

        assertEquals(Reason.NOT_A_MEMBER, refused(() -> registry.claim(group.groupId(), "pc-0", null, Seat.N1)));
        assertEquals(Reason.NOT_A_MEMBER, refused(() -> registry.claim(group.groupId(), "pc-9", "key-0", Seat.N1)));
    }

    @Test
    void letsOnlyTheOperatorMachineChangeTheDesign() {
        HostedGroupRegistry registry = registry();
        Group group = registry.create("A", member("pc-1"), "key-1");
        registry.join(group.groupId(), member("pc-2"), "key-2");
        registry.claim(group.groupId(), "pc-1", "key-1", Seat.OPERATOR);
        registry.claim(group.groupId(), "pc-2", "key-2", Seat.N1);

        Group changed = registry.design(group.groupId(), "pc-1", "key-1", "grid");

        assertEquals("grid", changed.design());
        assertEquals(Reason.NOT_A_MEMBER, refused(() -> registry.design(group.groupId(), "pc-2", "key-2", "local")));
        assertEquals("grid", registry.group().orElseThrow().design());
    }

    private HostedGroupRegistry registry() {
        return new HostedGroupRegistry(new FileRegistryStore(home));
    }

    private static Member member(String machineId) {
        return Member.joined(machineId, machineId, "10.0.0.1", NOW);
    }

    private static Reason refused(Runnable change) {
        return assertThrows(EnrollmentException.class, change::run).reason();
    }

    private static Reason outcome(Future<Reason> future) {
        try {
            return future.get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
