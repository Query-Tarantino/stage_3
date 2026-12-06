package org.ulpgc.tarantino.bench.freshness;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpFreshnessClusterTest {

    private static final String LOOPBACK = "127.0.0.1";

    private final List<String> asked = new CopyOnWriteArrayList<>();
    private final AtomicInteger ingestStatus = new AtomicInteger(202);
    private HttpServer gateway;
    private HttpServer worker;
    private HttpFreshnessCluster cluster;

    @BeforeEach
    void start() throws IOException {
        worker = server();
        worker.createContext("/ready/query", exchange -> answer(exchange, 200, "{\"ready\":true}"));
        worker.createContext("/search", exchange -> answer(exchange, 200,
                "{\"total\":2,\"results\":[{\"book_id\":84},{\"book_id\":1342}]}"));
        gateway = server();
        gateway.createContext("/control/workers", exchange -> answer(exchange, 200, "{\"workers\":["
                + "{\"worker_id\":\"n1-w1\",\"node\":\"n1\",\"host\":\"" + LOOPBACK + "\",\"port\":" + worker.getAddress().getPort() + ",\"alive\":true},"
                + "{\"worker_id\":\"n2-w1\",\"node\":\"n2\",\"host\":\"10.0.0.12\",\"port\":7000,\"alive\":false}]}"));
        gateway.createContext("/ingest/", exchange -> answer(exchange, ingestStatus.get(), "{\"book_id\":1342,\"status\":\"QUEUED\"}"));
        gateway.createContext("/index/status/", exchange -> answer(exchange, 200,
                exchange.getRequestURI().getPath().endsWith("/1342") ? "{\"book_id\":1342,\"status\":\"PUBLISHED\"}" : "{\"book_id\":84,\"status\":\"INDEXING\"}"));
        cluster = new HttpFreshnessCluster(URI.create("http://" + LOOPBACK + ":" + gateway.getAddress().getPort()));
    }

    @AfterEach
    void stop() {
        gateway.stop(0);
        worker.stop(0);
    }

    @Test
    void asksEachAliveWorkerAtItsOwnAddress() {
        List<Backend> workers = cluster.workers();

        assertEquals(List.of("n1-w1"), workers.stream().map(Backend::workerId).toList());
        assertTrue(cluster.ready(workers.getFirst()));
        assertTrue(cluster.shows(workers.getFirst(), "elizabeth bennet", 1342));
        assertFalse(cluster.shows(workers.getFirst(), "elizabeth bennet", 2600));
        assertTrue(asked.contains("GET /search?q=elizabeth+bennet&limit=100"));
    }

    @Test
    void readsTheAcknowledgedUpdateFromTheStatusOfTheBook() {
        assertTrue(cluster.published(1342));
        assertFalse(cluster.published(84));
    }

    @Test
    void ingestsThroughTheGatewayAndFailsOnAnyOtherAnswer() {
        cluster.ingest(1342);
        assertTrue(asked.contains("POST /ingest/1342"));

        ingestStatus.set(503);
        assertThrows(IllegalStateException.class, () -> cluster.ingest(1342));
    }

    @Test
    void readsAWorkerThatDoesNotAnswerAsNotYet() {
        Backend gone = new Backend("n3-w1", "n3", URI.create("http://" + LOOPBACK + ":1"));

        assertFalse(cluster.ready(gone));
        assertFalse(cluster.shows(gone, "elizabeth", 1342));
    }

    private HttpServer server() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.start();
        return server;
    }

    private void answer(HttpExchange exchange, int status, String body) {
        asked.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try (OutputStream output = exchange.getResponseBody()) {
            exchange.sendResponseHeaders(status, bytes.length);
            output.write(bytes);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }
}
