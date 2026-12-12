package org.ulpgc.tarantino.bench.manifest;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HttpClusterApiTest {

    private HttpServer cluster;
    private HttpClusterApi api;

    @BeforeEach
    void startClusterStandIn() throws IOException {
        cluster = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        cluster.createContext("/control/workers", exchange -> answer(exchange, 200,
                "{\"workers\": [{\"worker_id\": \"n1-w1\", \"node\": \"n1\", \"alive\": true}]}"));
        cluster.createContext("/internal/time", exchange -> answer(exchange, 200, "{\"now\": \"2026-12-09T10:05:02.481Z\"}"));
        cluster.start();
        api = HttpClusterApi.of("http://127.0.0.1:" + cluster.getAddress().getPort());
    }

    @AfterEach
    void stopClusterStandIn() {
        cluster.stop(0);
    }

    @Test
    void listsTheWorkersOfControlAndAsksAProcessItsClock() {
        assertEquals("n1-w1", api.workers().getFirst().path("worker_id").asText());
        assertEquals(Instant.parse("2026-12-09T10:05:02.481Z"), api.now("127.0.0.1", cluster.getAddress().getPort()));
    }

    @Test
    void refusesAnAnswerThatIsNotOk() {
        cluster.createContext("/control/", exchange -> answer(exchange, 503, "{}"));

        assertThrows(IllegalStateException.class, () -> HttpClusterApi.of("http://127.0.0.1:" + cluster.getAddress().getPort() + "/control").workers());
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream response = exchange.getResponseBody()) {
            response.write(bytes);
        }
    }
}
