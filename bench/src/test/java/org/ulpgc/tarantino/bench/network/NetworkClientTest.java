package org.ulpgc.tarantino.bench.network;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetworkClientTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final NetworkProbe SHORT = new NetworkProbe(200, 64, Duration.ofMillis(300));
    private static final long SERVER_SECONDS = 20;
    private static final Duration LATE_START = Duration.ofMillis(500);

    @Test
    void measuresTheRoundTripsAndTheThroughputOfALinkAndTheServerEndsWithItsClient() throws Exception {
        try (ServerSocket listening = new ServerSocket(0, 0, InetAddress.getByName(LOOPBACK))) {
            CompletableFuture<Void> server = serving(listening);

            LinkMeasure link = new NetworkClient(SHORT).measure(LOOPBACK, listening.getLocalPort());

            assertTrue(link.rttP50Micros() > 0, link.csvValues());
            assertTrue(link.rttP99Micros() >= link.rttP50Micros(), link.csvValues());
            assertTrue(link.throughputMibPerSecond() > 0, link.csvValues());
            assertDoesNotThrow(() -> server.get(SERVER_SECONDS, TimeUnit.SECONDS));
        }
    }

    @Test
    void waitsForAServerThatStartsAfterIt() throws Exception {
        int port;
        try (ServerSocket probe = new ServerSocket(0, 0, InetAddress.getByName(LOOPBACK))) {
            port = probe.getLocalPort();
        }
        CompletableFuture<Void> server = CompletableFuture.runAsync(() -> {
            try (ServerSocket listening = new ServerSocket(port, 0, InetAddress.getByName(LOOPBACK))) {
                new NetworkServer(SHORT).serveOneClient(listening);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }, CompletableFuture.delayedExecutor(LATE_START.toMillis(), TimeUnit.MILLISECONDS));

        LinkMeasure link = new NetworkClient(SHORT).measure(LOOPBACK, port);

        assertTrue(link.throughputMibPerSecond() > 0, link.csvValues());
        assertDoesNotThrow(() -> server.get(SERVER_SECONDS, TimeUnit.SECONDS));
    }

    @Test
    void theServerRefusesAConnectionThatSaysNeitherKind() throws Exception {
        try (ServerSocket listening = new ServerSocket(0, 0, InetAddress.getByName(LOOPBACK))) {
            CompletableFuture<Void> server = serving(listening);

            try (Socket socket = new Socket(LOOPBACK, listening.getLocalPort())) {
                OutputStream out = socket.getOutputStream();
                out.write('X');
                out.flush();
            }

            assertThrows(Exception.class, () -> server.get(SERVER_SECONDS, TimeUnit.SECONDS));
        }
    }

    @Test
    void printsItsMeasureInTheColumnsOfNetworkCsv() {
        assertEquals("212.0,655.5,111.13", new LinkMeasure(212.04, 655.5, 111.126).csvValues());
    }

    private static CompletableFuture<Void> serving(ServerSocket listening) {
        return CompletableFuture.runAsync(() -> {
            try {
                new NetworkServer(SHORT).serveOneClient(listening);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }
}
