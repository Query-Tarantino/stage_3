package org.ulpgc.tarantino.checks;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HealthAndHeadersChecksTest {

    private static final String VERSION = "g1-b28-3f2a9c1e";

    @Test
    void validatesStage3PublicOkAndErrorHeaders() throws Exception {
        CheckedClient.Response untracedOk = response(200, Map.of(
                "Content-Type", List.of("application/json"),
                "X-Request-Id", List.of("req-1"),
                "X-Tarantino-Worker", List.of("n1-w1"),
                "X-Tarantino-Node", List.of("n1"),
                "X-Tarantino-Index-Version", List.of(VERSION)
        ), "{}");
        assertDoesNotThrow(() -> Stage3HeaderChecks.assertPublicOkHeaders(untracedOk, false, "untraced"));
        assertThrows(AssertionError.class, () -> Stage3HeaderChecks.assertPublicOkHeaders(untracedOk, true, "missing trace"));

        CheckedClient.Response tracedOk = response(200, Map.of(
                "Content-Type", List.of("application/json"),
                "X-Request-Id", List.of("req-2"),
                "X-Tarantino-Worker", List.of("n1-w1"),
                "X-Tarantino-Node", List.of("n1"),
                "X-Tarantino-Index-Version", List.of(VERSION),
                "X-Tarantino-Computed-By", List.of("n1-w1,n3-w1")
        ), "{}");
        assertDoesNotThrow(() -> Stage3HeaderChecks.assertPublicOkHeaders(tracedOk, true, "traced"));
        assertThrows(AssertionError.class, () -> Stage3HeaderChecks.assertPublicOkHeaders(tracedOk, false, "unexpected trace"));

        CheckedClient.Response gateway503 = response(503, Map.of(
                "Content-Type", List.of("application/problem+json"),
                "X-Request-Id", List.of("req-503"),
                "Retry-After", List.of("5")
        ), "{\"type\":\"about:blank\",\"title\":\"Service Unavailable\",\"status\":503,\"code\":\"DEPENDENCY_UNAVAILABLE\"}");
        assertDoesNotThrow(() -> Stage3HeaderChecks.assertPublicErrorHeaders(gateway503, false, "gateway 503"));

        CheckedClient.Response errorWithComputedBy = response(400, Map.of(
                "Content-Type", List.of("application/problem+json"),
                "X-Request-Id", List.of("req-400"),
                "X-Tarantino-Computed-By", List.of("n1-w1")
        ), "{}");
        assertThrows(AssertionError.class, () -> Stage3HeaderChecks.assertPublicErrorHeaders(errorWithComputedBy, false, "400 trace leak"));

        CheckedClient.Response error503WithIndexVersion = response(503, Map.of(
                "Content-Type", List.of("application/problem+json"),
                "X-Request-Id", List.of("req-503b"),
                "Retry-After", List.of("5"),
                "X-Tarantino-Index-Version", List.of(VERSION)
        ), "{}");
        assertThrows(AssertionError.class, () -> Stage3HeaderChecks.assertPublicErrorHeaders(error503WithIndexVersion, false, "503 version leak"));
    }

    @Test
    void validatesHealthAndReadinessDistinguishingLivenessFromReadiness() throws Exception {
        assertDoesNotThrow(() -> Stage3HeaderChecks.assertHealthResponse(
                response(200, Map.of("Content-Type", List.of("application/json")), "{\"status\":\"UP\"}"), "n1-w1"));
        assertDoesNotThrow(() -> Stage3HeaderChecks.assertHealthResponse(
                response(503, Map.of("Content-Type", List.of("application/json"), "Retry-After", List.of("5")),
                        "{\"status\":\"DOWN\",\"down\":[\"mongo\",\"hazelcast\"]}"), "n1-w1"));

        assertThrows(AssertionError.class, () -> Stage3HeaderChecks.assertHealthResponse(
                response(503, Map.of("Content-Type", List.of("application/json")),
                        "{\"status\":\"DOWN\",\"down\":[\"mongo\"]}"), "missing-retry-after"));
        assertThrows(AssertionError.class, () -> Stage3HeaderChecks.assertHealthResponse(
                response(503, Map.of("Content-Type", List.of("application/json"), "Retry-After", List.of("5")),
                        "{\"status\":\"DOWN\",\"down\":[\"activemq\"]}"), "legacy-dep"));

        assertDoesNotThrow(() -> Stage3HeaderChecks.assertReadinessResponse(
                response(200, Map.of("Content-Type", List.of("application/json")),
                        "{\"ready\":true,\"worker_id\":\"n1-w1\",\"node\":\"n1\",\"design\":\"local\",\"generation\":1,\"index_version\":\"" + VERSION + "\",\"books\":20,\"lag_seconds\":0,\"reasons\":[]}"),
                "n1-w1"));
        assertDoesNotThrow(() -> Stage3HeaderChecks.assertReadinessResponse(
                response(503, Map.of("Content-Type", List.of("application/json")),
                        "{\"ready\":false,\"worker_id\":\"n1-w1\",\"node\":\"n1\",\"design\":\"grid\",\"generation\":null,\"index_version\":null,\"books\":0,\"lag_seconds\":0,\"reasons\":[\"loading\",\"grid_not_joined\"]}"),
                "n1-w1"));
        assertThrows(AssertionError.class, () -> Stage3HeaderChecks.assertReadinessResponse(
                response(503, Map.of("Content-Type", List.of("application/json")),
                        "{\"ready\":false,\"worker_id\":\"n1-w1\",\"node\":\"n1\",\"design\":\"grid\",\"generation\":1,\"index_version\":\"" + VERSION + "\",\"books\":0,\"lag_seconds\":0,\"reasons\":[]}"),
                "empty-reasons"));
    }

    @Test
    void healthChecksProbesWorkersDirectAndFallsBackToSshForUnreachableControl() throws Exception {
        HttpServer workerServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int workerPort = workerServer.getAddress().getPort();
        workerServer.createContext("/health", exchange -> sendJson(exchange, 200, "{\"status\":\"UP\"}"));
        workerServer.createContext("/ready/query", exchange -> sendJson(exchange, 503,
                "{\"ready\":false,\"worker_id\":\"n1-w1\",\"node\":\"n1\",\"design\":\"local\",\"generation\":null,\"index_version\":null,\"books\":0,\"lag_seconds\":0,\"reasons\":[\"loading\"]}"));
        workerServer.start();

        HttpServer controlApi = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        controlApi.createContext("/control/workers", exchange -> sendJson(exchange, 200,
                "{\"workers\":[{\"worker_id\":\"n1-w1\",\"node\":\"n1\",\"host\":\"127.0.0.1\",\"port\":" + workerPort + ",\"alive\":true,\"roles_active\":[\"query\"]}]}"));
        controlApi.start();

        try {
            OpenApiValidator validator = OpenApiValidator.load(RepositoryFiles.require("api/openapi.yaml"));
            CheckedClient client = new CheckedClient(validator, Duration.ofSeconds(2), Duration.ofSeconds(5));
            NodeInventory inventory = new NodeInventory(List.of(new NodeInventory.Node("n1", "127.0.0.1")), Optional.empty());

            RemoteExecutor fakeSsh = (command, timeout) -> new RemoteExecutor.CommandResult(
                    0, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n{\"status\":\"UP\"}", "");
            InsideCompose insideCompose = new InsideCompose(
                    client, new SshRemoteClient(fakeSsh, Optional.empty(), Duration.ofSeconds(2), Duration.ofSeconds(5)));

            HealthChecks checks = new HealthChecks(
                    client,
                    "http://127.0.0.1:" + controlApi.getAddress().getPort(),
                    Optional.of(inventory),
                    Optional.of(insideCompose));
            List<HealthChecks.ProbeSummary> results = checks.check();
            assertEquals(2, results.size());
            assertEquals("n1-w1", results.get(0).target());
            assertEquals(200, results.get(0).livenessStatus());
            assertEquals(503, results.get(0).readinessStatus());
            assertFalse(results.get(0).ready());
            assertEquals("control-n1", results.get(1).target());
            assertEquals(200, results.get(1).livenessStatus());
        } finally {
            workerServer.stop(0);
            controlApi.stop(0);
        }
    }

    @Test
    void entryPortChecksRejectsInternalPathsOnPublicPort() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] payload = "{\"type\":\"about:blank\",\"title\":\"Not Found\",\"status\":404,\"detail\":\"The requested path does not exist\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/problem+json");
            exchange.getResponseHeaders().add("X-Request-Id", "req-404");
            exchange.sendResponseHeaders(404, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        server.start();
        try {
            OpenApiValidator validator = OpenApiValidator.load(RepositoryFiles.require("api/openapi.yaml"));
            CheckedClient client = new CheckedClient(validator);
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            EntryPortChecks entryPortChecks = new EntryPortChecks(client, base, base);
            assertDoesNotThrow(entryPortChecks::check);
            assertTrue(true);
        } finally {
            server.stop(0);
        }
    }

    private static CheckedClient.Response response(int status, Map<String, List<String>> headers, String body) throws Exception {
        return new CheckedClient.Response(status, headers, body, TarantinoJson.mapper().readTree(body));
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
