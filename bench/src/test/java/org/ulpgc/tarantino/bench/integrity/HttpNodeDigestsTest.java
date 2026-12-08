package org.ulpgc.tarantino.bench.integrity;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerAddress;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HttpNodeDigestsTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String DIGEST = "9f2c41e1";
    private static final int GOOD_COPY = 1;
    private static final int OTHER_COPY = 2;
    private static final int NO_COPY = 3;
    private static final int FAILING = 4;

    private HttpServer worker;
    private HttpServer failingWorker;

    @BeforeEach
    void startTwoWorkersOfOneNode() throws IOException {
        worker = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        worker.createContext("/internal/documents/", exchange -> {
            int bookId = Integer.parseInt(exchange.getRequestURI().getPath().split("/")[3]);
            switch (bookId) {
                case GOOD_COPY -> answer(exchange, 200, "{\"book_id\": 1, \"node\": \"n1\", \"sha256\": \"" + DIGEST + "\", \"bytes\": 19}");
                case OTHER_COPY -> answer(exchange, 200, "{\"book_id\": 2, \"node\": \"n1\", \"sha256\": \"another\", \"bytes\": 19}");
                case NO_COPY -> answer(exchange, 404, "{\"code\": \"BOOK_NOT_FOUND\"}");
                default -> answer(exchange, 503, "{\"code\": \"DEPENDENCY_UNAVAILABLE\"}");
            }
        });
        worker.start();
        failingWorker = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        failingWorker.createContext("/", exchange -> answer(exchange, 503, "{}"));
        failingWorker.start();
    }

    @AfterEach
    void stopTheWorkers() {
        worker.stop(0);
        failingWorker.stop(0);
    }

    @Test
    void comparesTheCopysDigestWithTheExpectedOne() {
        NodeDigests digests = digests(List.of(address("n1-w1", worker)));

        assertEquals(CopyState.OK, digests.copy("n1", GOOD_COPY, DIGEST));
        assertEquals(CopyState.CORRUPT, digests.copy("n1", OTHER_COPY, DIGEST));
        assertEquals(CopyState.ABSENT, digests.copy("n1", NO_COPY, DIGEST));
    }

    @Test
    void asksTheNextAliveWorkerOfTheNodeWhenOneGivesNeither200Nor404() {
        NodeDigests digests = digests(List.of(address("n1-w1", failingWorker), address("n1-w2", worker)));

        assertEquals(CopyState.OK, digests.copy("n1", GOOD_COPY, DIGEST));
    }

    @Test
    void asksAWorkerThatGaveNoAnswerNoMoreDuringTheCheck() throws IOException {
        AtomicInteger asked = new AtomicInteger();
        HttpServer silentWorker = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        silentWorker.createContext("/", exchange -> {
            asked.incrementAndGet();
            exchange.close();
        });
        silentWorker.start();
        try {
            NodeDigests digests = digests(List.of(address("n1-w1", silentWorker), address("n1-w2", worker)));

            assertEquals(CopyState.OK, digests.copy("n1", GOOD_COPY, DIGEST));
            int askedForTheFirstBook = asked.get();
            assertEquals(CopyState.ABSENT, digests.copy("n1", NO_COPY, DIGEST));
            assertEquals(askedForTheFirstBook, asked.get());
        } finally {
            silentWorker.stop(0);
        }
    }

    @Test
    void aNodeWithoutAnAliveWorkerOrAnAnswerIsUnreachable() {
        NodeDigests digests = digests(List.of(address("n1-w1", worker)));

        assertEquals(CopyState.UNREACHABLE, digests.copy("n3", GOOD_COPY, DIGEST));
        assertEquals(CopyState.UNREACHABLE, digests.copy("n1", FAILING, DIGEST));
    }

    private static NodeDigests digests(List<WorkerAddress> alive) {
        return new HttpNodeDigests(alive, new WorkerRequests(HttpClient.newHttpClient(), Duration.ofSeconds(5)));
    }

    private static WorkerAddress address(String workerId, HttpServer server) {
        return new WorkerAddress(workerId, "n1", LOOPBACK, server.getAddress().getPort());
    }

    private static void answer(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
