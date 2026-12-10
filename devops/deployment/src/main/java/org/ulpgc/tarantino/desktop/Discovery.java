package org.ulpgc.tarantino.desktop;

import org.ulpgc.tarantino.common.json.TarantinoJson;
import java.io.IOException;
import java.net.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

public final class Discovery implements AutoCloseable {
    public record Entry(GroupNetwork.Address address, GroupRegistry.Group group,String enrollment) {}
    private record Seen(Entry entry, Instant seen) {}
    private static final int PORT = 41753;
    private final Map<UUID,Seen> groups = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
    private DatagramSocket socket;

    public Discovery(Supplier<Entry> own) {
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            socket.bind(new InetSocketAddress(PORT));
            Thread.ofVirtual().start(this::receive);
            timer.scheduleWithFixedDelay(() -> announce(own.get()),0,2,TimeUnit.SECONDS);
        } catch (IOException unavailable) {
            if (socket != null) socket.close();
        }
    }

    private void announce(Entry entry) {
        if (entry == null) return;
        byte[] bytes = TarantinoJson.write(entry).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try {
            for (var adapter : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!adapter.isUp()) continue;
                for (var address : adapter.getInterfaceAddresses()) {
                    if (address.getBroadcast() != null)
                        socket.send(new DatagramPacket(bytes, bytes.length, address.getBroadcast(), PORT));
                }
            }
        } catch (IOException ignored) {}
    }

    private void receive() {
        byte[] bytes = new byte[8192];
        while (!socket.isClosed()) {
            DatagramPacket packet = new DatagramPacket(bytes,bytes.length);
            try {
                socket.receive(packet);
                Entry entry = TarantinoJson.mapper().readValue(bytes,0,packet.getLength(),Entry.class);
                if (entry.group().id().equals(entry.address().groupId()) && entry.address().host().equals(packet.getAddress().getHostAddress()))
                    groups.put(entry.group().id(), new Seen(entry,Instant.now()));
            } catch (IOException | RuntimeException ignored) {}
        }
    }

    public List<Entry> nearby() {
        Instant expiry = Instant.now().minusSeconds(10);
        groups.values().removeIf(seen -> seen.seen().isBefore(expiry));
        return groups.values().stream().map(Seen::entry).sorted(Comparator.comparing(e -> e.group().label())).toList();
    }

    public void close() {
        timer.shutdownNow();
        if (socket != null) socket.close();
    }
}
