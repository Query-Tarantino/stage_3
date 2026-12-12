package org.ulpgc.tarantino.devops.deployment.adapters;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.devops.deployment.model.group.Announcement;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UdpDiscoveryTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String NOT_THIS_COMPUTER = "203.0.113.1";
    private static final Duration WAIT = Duration.ofSeconds(5);
    private static final Duration POLL = Duration.ofMillis(20);
    private static final Announcement OWN = new Announcement("group-a", "A", "127.0.0.1:7071", List.of(), List.of(Seat.N1));
    private static final Announcement OTHER = new Announcement("group-b", "B", "10.0.0.20:7071", List.of(), List.of(Seat.N2));

    private final List<Announcement> heard = new CopyOnWriteArrayList<>();

    @Test
    void hearsItsOwnGroupDirectlyAndAnotherGroupsDatagramButNotWhatIsNoAnnouncement() throws Exception {
        int port = freeUdpPort();
        try (UdpDiscovery discovery = new UdpDiscovery(port, LOOPBACK, () -> Optional.of(OWN), heard::add).start()) {
            assertTrue(within(() -> heard.contains(OWN)));

            send(port, "not an announcement");
            send(port, TarantinoJson.write(OTHER));

            assertTrue(within(() -> heard.contains(OTHER)));
        }
        assertEquals(List.of(OWN, OTHER), heard.stream().distinct().toList());
    }

    @Test
    void announcesNothingWithoutAGroup() throws Exception {
        int port = freeUdpPort();
        try (UdpDiscovery discovery = new UdpDiscovery(port, LOOPBACK, Optional::empty, heard::add).start()) {
            send(port, TarantinoJson.write(OTHER));

            assertTrue(within(() -> heard.contains(OTHER)));
        }
        assertEquals(List.of(OTHER), heard);
    }

    @Test
    void refusesALanAddressThatIsNotThisComputers() throws IOException {
        UdpDiscovery discovery = new UdpDiscovery(freeUdpPort(), NOT_THIS_COMPUTER, Optional::empty, heard::add);

        assertThrows(UncheckedIOException.class, discovery::start);
    }

    private static void send(int port, String text) throws IOException {
        byte[] datagram = text.getBytes(StandardCharsets.UTF_8);
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.send(new DatagramPacket(datagram, datagram.length, InetAddress.getByName(LOOPBACK), port));
        }
    }

    private static int freeUdpPort() throws IOException {
        try (DatagramSocket socket = new DatagramSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static boolean within(BooleanSupplier condition) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (!condition.getAsBoolean() && Instant.now().isBefore(deadline)) {
            Thread.sleep(POLL);
        }
        return condition.getAsBoolean();
    }
}
