package org.ulpgc.tarantino.devops.deployment.adapters;

import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.devops.deployment.model.group.Announcement;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Discovery on {@code TARANTINO_DISCOVERY_PORT}: one datagram every 2 s to the broadcast address of the LAN, sent from
 * the LAN address so it leaves by that interface and not by a virtual one, and every one heard. This computer's own
 * group is heard directly, since a broadcast does not come back to the computer that sent it (SPEC §14.3).
 */
public final class UdpDiscovery implements AutoCloseable {

    public static final Duration EVERY = Duration.ofSeconds(2);
    private static final int LARGEST_DATAGRAM = 65_507;
    private static final String EVERY_NETWORK = "255.255.255.255";

    private final int port;
    private final String lanAddress;
    private final Supplier<Optional<Announcement>> own;
    private final Consumer<Announcement> heard;
    private final ScheduledExecutorService sender = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("discovery-sender").factory());
    private DatagramSocket socket;
    private DatagramSocket outgoing;
    private Thread listener;

    public UdpDiscovery(int port, String lanAddress, Supplier<Optional<Announcement>> own, Consumer<Announcement> heard) {
        this.port = port;
        this.lanAddress = lanAddress;
        this.own = own;
        this.heard = heard;
    }

    public UdpDiscovery start() {
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            socket.bind(new InetSocketAddress(port));
            outgoing = new DatagramSocket(new InetSocketAddress(InetAddress.getByName(lanAddress), 0));
            outgoing.setBroadcast(true);
        } catch (IOException portTaken) {
            close();
            throw new UncheckedIOException("The discovery port " + port + " or the address " + lanAddress + " cannot be used", portTaken);
        }
        listener = Thread.ofVirtual().name("discovery-listener").start(this::listen);
        InetAddress broadcast = broadcastAddress();
        sender.scheduleAtFixedRate(() -> announce(broadcast), 0, EVERY.toMillis(), TimeUnit.MILLISECONDS);
        return this;
    }

    @Override
    public void close() {
        sender.shutdownNow();
        Optional.ofNullable(socket).ifPresent(DatagramSocket::close);
        Optional.ofNullable(outgoing).ifPresent(DatagramSocket::close);
        Optional.ofNullable(listener).ifPresent(Thread::interrupt);
    }

    private void listen() {
        byte[] buffer = new byte[LARGEST_DATAGRAM];
        while (!socket.isClosed()) {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                socket.receive(packet);
                heard.accept(TarantinoJson.read(new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8), Announcement.class));
            } catch (IOException closed) {
                return;
            } catch (RuntimeException notAnAnnouncement) {
                continue;
            }
        }
    }

    private void announce(InetAddress broadcast) {
        try {
            Optional<Announcement> announcement = own.get();
            if (announcement.isEmpty()) {
                return;
            }
            heard.accept(announcement.get());
            byte[] datagram = TarantinoJson.write(announcement.get()).getBytes(StandardCharsets.UTF_8);
            outgoing.send(new DatagramPacket(datagram, datagram.length, broadcast, port));
        } catch (IOException | RuntimeException notSentThisTime) {
            return;
        }
    }

    private InetAddress broadcastAddress() {
        try {
            InetAddress own = InetAddress.getByName(lanAddress);
            NetworkInterface lan = NetworkInterface.getByInetAddress(own);
            InetAddress fallback = InetAddress.getByName(EVERY_NETWORK);
            if (lan == null) {
                return fallback;
            }
            return lan.getInterfaceAddresses().stream()
                    .filter(address -> address.getAddress().equals(own))
                    .map(InterfaceAddress::getBroadcast).filter(Objects::nonNull).findFirst().orElse(fallback);
        } catch (IOException unknown) {
            throw new UncheckedIOException(unknown);
        }
    }
}
