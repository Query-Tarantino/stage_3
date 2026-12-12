package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.deployment.adapters.FileMachineStore;
import org.ulpgc.tarantino.devops.deployment.adapters.FileRegistryStore;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.HttpRegistryClient;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.HostedGroupRegistry;
import org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException;
import org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException.Reason;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.group.MachineIdentity;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EnrollmentOverHttpTest {

    private static final String LOOPBACK = "127.0.0.1";

    @TempDir
    Path root;

    private Javalin registryServer;

    @AfterEach
    void stop() {
        Optional.ofNullable(registryServer).ifPresent(Javalin::stop);
    }

    @Test
    void twoComputersThatClaimOneSeatAtOnceGetItOnceAndTheOtherSeesWhoHasIt() throws Exception {
        int peerPort = freePort();
        Enrollment creator = computer("pc-a", peerPort, true);
        Group created = creator.create("A");
        String code = creator.membership().orElseThrow().registry().code(created.groupId());
        Enrollment first = computer("pc-b", freePort(), false);
        Enrollment second = computer("pc-c", freePort(), false);
        first.join(code);
        second.join(LOOPBACK + ":" + peerPort);

        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<Reason>> claims = List.of(first, second).stream()
                .map(computer -> CompletableFuture.supplyAsync(() -> claimN1(computer, start))).toList();
        start.countDown();
        List<Reason> outcomes = claims.stream().map(CompletableFuture::join).toList();

        assertEquals(1, outcomes.stream().filter(outcome -> outcome == null).count());
        assertEquals(1, outcomes.stream().filter(outcome -> outcome == Reason.SEAT_TAKEN).count());
        Group seen = (outcomes.getFirst() == null ? second : first).membership().orElseThrow().copy();
        assertEquals(3, seen.members().size());
        assertEquals(1, seen.members().stream().filter(member -> member.holds(Seat.N1)).count());
    }

    @Test
    void refusesAComputerWithoutItsKeyAndKeepsTheCopyWhileTheRegistryIsDown() throws Exception {
        int peerPort = freePort();
        Group created = computer("pc-a", peerPort, true).create("B");
        Enrollment member = computer("pc-b", freePort(), false);
        member.join(LOOPBACK + ":" + peerPort + "/" + created.groupId());
        LocalMachine impostor = new LocalMachine(new MachineIdentity(member.machine().machineId(), "not-its-key"), "pc-x", LOOPBACK);

        EnrollmentException refused = assertThrows(EnrollmentException.class, () -> new HttpRegistryClient()
                .seat(member.membership().orElseThrow().registry(), created.groupId(), impostor, Seat.N2));
        registryServer.stop();

        assertEquals(Reason.NOT_A_MEMBER, refused.reason());
        assertEquals(2, member.refresh().orElseThrow().members().size());
    }

    private Enrollment computer(String name, int peerPort, boolean keepsRegistry) throws IOException {
        Path home = Files.createDirectories(root.resolve(name));
        HostedGroupRegistry hosted = new HostedGroupRegistry(new FileRegistryStore(home));
        if (keepsRegistry) {
            registryServer = PeerServer.start(peerPort, List.of(new PeerApi(hosted, Clock.systemUTC())::register)).orElseThrow();
        }
        FileMachineStore machines = new FileMachineStore(home);
        LocalMachine machine = new LocalMachine(machines.identity(), name, LOOPBACK);
        return new Enrollment(machine, peerPort, machines, hosted, new HttpRegistryClient(), Clock.systemUTC());
    }

    private static Reason claimN1(Enrollment computer, CountDownLatch start) {
        try {
            start.await();
            computer.claim(Seat.N1);
            return null;
        } catch (EnrollmentException refused) {
            return refused.reason();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket free = new ServerSocket(0)) {
            return free.getLocalPort();
        }
    }
}
