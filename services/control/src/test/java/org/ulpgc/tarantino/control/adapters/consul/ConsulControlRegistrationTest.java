package org.ulpgc.tarantino.control.adapters.consul;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsulControlRegistrationTest {

    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final AtomicInteger failuresLeft = new AtomicInteger();
    private HttpServer agent;

    @BeforeEach
    void startAgent() throws IOException {
        agent = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        agent.createContext("/v1/agent/service/", this::answer);
        agent.start();
    }

    @AfterEach
    void stopAgent() {
        agent.stop(0);
    }

    @Test
    void registersTarantinoControlWithItsHealthCheck() throws IOException {
        ConsulControlRegistration.of(config(Map.of("TARANTINO_CONSUL", agentUrl()))).orElseThrow().register();

        assertEquals(List.of("PUT /v1/agent/service/register"), calls);
        JsonNode service = TarantinoJson.mapper().readTree(bodies.getFirst());
        assertEquals("control-n2", service.path("ID").asText());
        assertEquals("tarantino-control", service.path("Name").asText());
        assertEquals("10.0.0.12", service.path("Address").asText());
        assertEquals(7004, service.path("Port").asInt());
        assertEquals(Map.of("worker_id", "control-n2", "node", "n2", "design", "grid"),
                TarantinoJson.mapper().convertValue(service.path("Meta"), Map.class));
        assertEquals("http://10.0.0.12:7004/health", service.path("Check").path("HTTP").asText());
        assertEquals("5s", service.path("Check").path("Interval").asText());
        assertEquals("1s", service.path("Check").path("Timeout").asText());
        assertEquals("10m", service.path("Check").path("DeregisterCriticalServiceAfter").asText());
    }

    @Test
    void retriesUntilTheAgentAnswers() {
        failuresLeft.set(1);

        ConsulControlRegistration.of(config(Map.of("TARANTINO_CONSUL", agentUrl()))).orElseThrow().register();

        assertEquals(2, calls.size());
    }

    @Test
    void deregistersItsServiceAndOnlyLogsAFailure() {
        ConsulControlRegistration registration = ConsulControlRegistration.of(config(Map.of("TARANTINO_CONSUL", agentUrl()))).orElseThrow();

        registration.deregister();
        failuresLeft.set(1);
        registration.deregister();

        assertEquals(List.of("PUT /v1/agent/service/deregister/control-n2", "PUT /v1/agent/service/deregister/control-n2"), calls);
    }

    @Test
    void registersNothingWithoutTarantinoConsul() {
        assertTrue(ConsulControlRegistration.of(config(Map.of())).isEmpty());
    }

    private void answer(HttpExchange exchange) throws IOException {
        calls.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
        bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        int status = failuresLeft.getAndUpdate(left -> Math.max(0, left - 1)) > 0 ? 503 : 200;
        exchange.sendResponseHeaders(status, 0);
        try (OutputStream body = exchange.getResponseBody()) {
            body.write(new byte[0]);
        }
    }

    private String agentUrl() {
        return "http://127.0.0.1:" + agent.getAddress().getPort();
    }

    private static TarantinoConfig config(Map<String, String> consul) {
        Map<String, String> environment = new HashMap<>(Map.of("TARANTINO_NODE", "n2", "TARANTINO_ADVERTISE_HOST", "10.0.0.12",
                "TARANTINO_CHECK_SECONDS", "5", "TARANTINO_INDEX_DESIGN", "grid"));
        environment.putAll(consul);
        return TarantinoConfig.from(environment, TarantinoService.CONTROL);
    }
}
