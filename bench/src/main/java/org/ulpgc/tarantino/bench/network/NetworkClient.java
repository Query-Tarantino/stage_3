package org.ulpgc.tarantino.bench.network;

import org.ulpgc.tarantino.bench.stats.SummaryStats;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * The near end of one measure (SPEC §9): the round trips of a small message on one connection, then a bulk transfer on
 * another, whose throughput counts the bytes the server says it received, up to its answer. A connection that is
 * refused is tried again for a while, because the server on the other computer may still be starting.
 */
public final class NetworkClient {

    private static final double NANOS_PER_MICRO = 1_000.0;
    private static final double NANOS_PER_SECOND = 1_000_000_000.0;
    private static final double BYTES_PER_MIB = 1024.0 * 1024.0;

    private final NetworkProbe probe;

    public NetworkClient(NetworkProbe probe) {
        this.probe = probe;
    }

    public LinkMeasure measure(String host, int port) throws IOException {
        SummaryStats.Metrics roundTrips = SummaryStats.calculate(roundTripMicros(host, port));
        return new LinkMeasure(roundTrips.p50(), roundTrips.p99(), bulkMibPerSecond(host, port));
    }

    private List<Double> roundTripMicros(String host, int port) throws IOException {
        try (Socket socket = connect(host, port, NetworkProbe.ROUND_TRIPS)) {
            byte[] message = new byte[probe.messageBytes()];
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            List<Double> micros = new ArrayList<>(probe.rounds());
            for (int round = 0; round < probe.rounds(); round++) {
                long sent = System.nanoTime();
                out.write(message);
                if (in.readNBytes(message, 0, message.length) != message.length) {
                    throw new IOException("The server closed the round trips after " + round);
                }
                micros.add((System.nanoTime() - sent) / NANOS_PER_MICRO);
            }
            return micros;
        }
    }

    private double bulkMibPerSecond(String host, int port) throws IOException {
        try (Socket socket = connect(host, port, NetworkProbe.BULK)) {
            byte[] chunk = new byte[NetworkProbe.BULK_CHUNK_BYTES];
            OutputStream out = socket.getOutputStream();
            long started = System.nanoTime();
            long deadline = started + probe.bulk().toNanos();
            while (System.nanoTime() < deadline) {
                out.write(chunk);
            }
            socket.shutdownOutput();
            long received = new DataInputStream(socket.getInputStream()).readLong();
            double seconds = (System.nanoTime() - started) / NANOS_PER_SECOND;
            return received / BYTES_PER_MIB / seconds;
        }
    }

    private static Socket connect(String host, int port, int kind) throws IOException {
        Socket socket = connectOnceItListens(new InetSocketAddress(host, port));
        socket.setSoTimeout((int) NetworkProbe.SOCKET_TIMEOUT.toMillis());
        socket.setTcpNoDelay(true);
        socket.getOutputStream().write(kind);
        return socket;
    }

    private static Socket connectOnceItListens(InetSocketAddress server) throws IOException {
        long deadline = System.nanoTime() + NetworkProbe.SERVER_START.toNanos();
        while (true) {
            Socket socket = new Socket();
            try {
                socket.connect(server, (int) NetworkProbe.SOCKET_TIMEOUT.toMillis());
                return socket;
            } catch (ConnectException refused) {
                socket.close();
                if (System.nanoTime() > deadline) {
                    throw refused;
                }
                pause();
            }
        }
    }

    private static void pause() throws IOException {
        try {
            Thread.sleep(NetworkProbe.RECONNECT_PAUSE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for the server", e);
        }
    }
}
