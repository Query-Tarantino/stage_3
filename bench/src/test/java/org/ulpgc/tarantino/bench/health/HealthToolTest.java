package org.ulpgc.tarantino.bench.health;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.config.ToolEnvironment;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HealthToolTest {

    private static final String PASSING_JSON = """
            [
              {
                "Node": {"Node": "n1", "Address": "10.0.0.1"},
                "Service": {
                  "ID": "n1-w1-query",
                  "Address": "10.0.0.1",
                  "Port": 8080,
                  "Meta": {"worker_id": "n1-w1", "node": "n1", "design": "local"}
                },
                "Checks": [
                  {"CheckID": "serfHealth", "ServiceID": "", "Status": "passing", "Output": "alive"},
                  {"CheckID": "service:n1-w1-query", "ServiceID": "n1-w1-query", "Status": "passing", "Output": "ready"}
                ]
              }
            ]
            """;

    @Test
    void rejectsMissingArgumentsOrConsulUrl(@TempDir Path tempDir) {
        CountDownLatch stop = new CountDownLatch(0);
        assertEquals(2, HealthTool.run(List.of(), key -> "http://127.0.0.1:8500", Duration.ofMillis(20), stop, false));
        assertEquals(2, HealthTool.run(
                List.of(tempDir.toString()), key -> null, Duration.ofMillis(20), stop, false));
        assertEquals(2, HealthTool.run(
                List.of(tempDir.toString()), key -> "not-a-url", Duration.ofMillis(20), stop, false));
    }

    @Test
    void pollsConsulAndWritesHealthCsvUntilStopped(@TempDir Path tempDir) throws Exception {
        CountDownLatch observedThreePolls = new CountDownLatch(3);
        AtomicInteger callCount = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/health/service/tarantino-query", exchange -> {
            int attempt = callCount.incrementAndGet();
            int status;
            byte[] body;
            if (attempt == 1) {
                status = 200;
                body = PASSING_JSON.getBytes(StandardCharsets.UTF_8);
            } else if (attempt == 2) {
                status = 200;
                body = "[]".getBytes(StandardCharsets.UTF_8);
            } else {
                status = 500;
                body = "error".getBytes(StandardCharsets.UTF_8);
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
            observedThreePolls.countDown();
        });
        server.start();
        CountDownLatch stop = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            Future<Integer> exitCode = executor.submit(() -> HealthTool.run(
                    List.of(tempDir.toString()),
                    key -> HealthTool.CONSUL_ENV.equals(key) ? baseUrl : null,
                    Duration.ofMillis(25),
                    stop,
                    false));
            assertTrue(observedThreePolls.await(5, TimeUnit.SECONDS));
            stop.countDown();
            assertEquals(0, exitCode.get(5, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
            server.stop(0);
        }

        List<String> lines = Files.readAllLines(tempDir.resolve(HealthCsvWriter.FILE_NAME));
        assertTrue(lines.size() >= 4, "Expected header plus at least 3 polls, got: " + lines);
        assertEquals(HealthCsvWriter.HEADER, lines.get(0));
        assertTrue(lines.get(1).endsWith(",n1-w1,passing,"), "Unexpected row 1: " + lines.get(1));
        assertTrue(lines.get(2).endsWith(",,,"), "Unexpected row 2: " + lines.get(2));
        assertTrue(lines.get(3).endsWith(",,,http_error"), "Unexpected row 3: " + lines.get(3));
    }

    @Test
    void runsInAnotherToolsJvmWithTheEnvironmentOfItsCallUntilStopped(@TempDir Path tempDir) throws Exception {
        CountDownLatch polled = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/health/service/tarantino-query", exchange -> {
            byte[] body = PASSING_JSON.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
            polled.countDown();
        });
        server.start();
        CountDownLatch stop = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Map<String, String> call = Map.of(HealthTool.CONSUL_ENV, "http://127.0.0.1:" + server.getAddress().getPort());
            Future<Integer> exitCode = executor.submit(() -> ToolEnvironment.with(call, () -> HealthTool.runUntil(List.of(tempDir.toString()), stop)));
            assertTrue(polled.await(5, TimeUnit.SECONDS));
            stop.countDown();
            assertEquals(0, exitCode.get(5, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
            server.stop(0);
        }
        assertTrue(Files.readAllLines(tempDir.resolve(HealthCsvWriter.FILE_NAME)).get(1).endsWith(",n1-w1,passing,"));
    }
}
