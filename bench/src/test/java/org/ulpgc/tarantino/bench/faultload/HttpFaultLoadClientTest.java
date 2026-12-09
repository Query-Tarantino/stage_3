package org.ulpgc.tarantino.bench.faultload;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpFaultLoadClientTest {

    @Test
    void capturesOkResponseHeadersAndExecutesHttpErrorsWithoutRetrying() throws Exception {
        AtomicInteger okCalls = new AtomicInteger();
        AtomicInteger errorCalls = new AtomicInteger();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/documents/pride+prejudice", exchange -> {
            okCalls.incrementAndGet();
            exchange.getResponseHeaders().add("X-Request-Id", "req-ok-1");
            exchange.getResponseHeaders().add("X-Tarantino-Worker", "n1-w1");
            exchange.getResponseHeaders().add("X-Tarantino-Node", "n1");
            exchange.getResponseHeaders().add("X-Tarantino-Index-Version", "g1-b5-abcdef01");
            byte[] body = "{\"total\":1}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/documents/unavailable", exchange -> {
            errorCalls.incrementAndGet();
            exchange.getResponseHeaders().add("X-Request-Id", "req-503-1");
            byte[] body = "{\"status\":503}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(503, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try (HttpFaultLoadClient client = new HttpFaultLoadClient(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/",
                Duration.ofSeconds(2))) {
            FaultLoadClient.Response okResponse = client.execute("/documents/pride+prejudice", Duration.ofSeconds(2));
            FaultLoadClient.HttpReply ok = assertInstanceOf(FaultLoadClient.HttpReply.class, okResponse);
            assertEquals(200, ok.status());
            assertEquals(Optional.of("req-ok-1"), ok.requestId());
            assertEquals(Optional.of("n1-w1"), ok.worker());
            assertEquals(Optional.of("n1"), ok.node());
            assertEquals(Optional.of("g1-b5-abcdef01"), ok.indexVersion());
            assertEquals(Optional.empty(), ok.body());
            assertEquals(1, okCalls.get());

            FaultLoadClient.Response probeResponse = client.execute("/documents/pride+prejudice", Duration.ofSeconds(2), true);
            FaultLoadClient.HttpReply probeOk = assertInstanceOf(FaultLoadClient.HttpReply.class, probeResponse);
            assertEquals(200, probeOk.status());
            assertEquals(Optional.of("{\"total\":1}"), probeOk.body());
            assertEquals(2, okCalls.get());

            FaultLoadClient.Response errResponse = client.execute("/documents/unavailable", Duration.ofSeconds(2), true);
            FaultLoadClient.HttpReply err = assertInstanceOf(FaultLoadClient.HttpReply.class, errResponse);
            assertEquals(503, err.status());
            assertEquals(Optional.of("req-503-1"), err.requestId());
            assertEquals(Optional.empty(), err.worker());
            assertEquals(Optional.empty(), err.body());
            assertEquals(1, errorCalls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void returnsTimedOutOnceWithoutRetryingWhenServerDoesNotRespondInTime() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch requestArrived = new CountDownLatch(1);
        CountDownLatch releaseHandler = new CountDownLatch(1);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/documents/slow", exchange -> {
            calls.incrementAndGet();
            requestArrived.countDown();
            try {
                releaseHandler.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();

        try (HttpFaultLoadClient client = new HttpFaultLoadClient(
                "http://127.0.0.1:" + server.getAddress().getPort(),
                Duration.ofSeconds(1))) {
            FaultLoadClient.Response response = client.execute("/documents/slow", Duration.ofMillis(120));
            assertInstanceOf(FaultLoadClient.TimedOut.class, response);
            assertTrue(requestArrived.await(2, TimeUnit.SECONDS));
            assertEquals(1, calls.get());
        } finally {
            releaseHandler.countDown();
            server.stop(0);
        }
    }

    @Test
    void returnsConnectionFailedAgainstClosedPortAndValidatesInputs() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }

        try (HttpFaultLoadClient client = new HttpFaultLoadClient(
                "http://127.0.0.1:" + closedPort, Duration.ofMillis(500))) {
            FaultLoadClient.Response response = client.execute("/documents/love", Duration.ofSeconds(1));
            assertInstanceOf(FaultLoadClient.ConnectionFailed.class, response);
            assertThrows(IllegalArgumentException.class, () -> client.execute("documents/love", Duration.ofSeconds(1)));
            assertThrows(IllegalArgumentException.class, () -> client.execute("/documents/love", Duration.ZERO));
        }

        assertThrows(NullPointerException.class, () -> new HttpFaultLoadClient(null, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new HttpFaultLoadClient("   ", Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new HttpFaultLoadClient("ftp://127.0.0.1:80", Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new HttpFaultLoadClient("/relative", Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new HttpFaultLoadClient("http://127.0.0.1:80", Duration.ZERO));
    }

    @Test
    void doesNotFollowRedirectsAndTrimsMultipleTrailingSlashes() throws Exception {
        AtomicInteger redirectCalls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/documents/moved", exchange -> {
            redirectCalls.incrementAndGet();
            exchange.getResponseHeaders().add("Location", "/documents/target");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();

        try (HttpFaultLoadClient client = new HttpFaultLoadClient(
                "http://127.0.0.1:" + server.getAddress().getPort() + "///",
                Duration.ofSeconds(2))) {
            FaultLoadClient.Response response = client.execute("/documents/moved", Duration.ofSeconds(2));
            FaultLoadClient.HttpReply reply = assertInstanceOf(FaultLoadClient.HttpReply.class, response);
            assertEquals(302, reply.status());
            assertEquals(1, redirectCalls.get());
        } finally {
            server.stop(0);
        }
    }
}
