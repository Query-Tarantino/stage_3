package org.ulpgc.tarantino.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsulRegistrationTest {

    private static final String HOST = "10.0.0.3";
    private static final int PORT = 7000;
    private static final int ANY_PORT = 0;
    private static final int NO_BACKLOG = 0;
    private static final int OK = 200;
    private static final int UNAVAILABLE = 503;
    private static final int NO_BODY = -1;
    private static final int AT_MOST_SECONDS = 120;

    private HttpServer agent;

    @AfterEach
    void stopAgent() {
        if (agent != null) {
            agent.stop(0);
        }
    }

    @Test
    void registersBothServicesOfThisWorkerWithTheirIdsAndChecks() throws IOException {
        List<Call> calls = fakeAgent(new AtomicInteger());

        ConsulRegistration.of(config(Optional.of(agentUrl()))).orElseThrow().register();

        assertEquals(List.of(
                new Call("PUT", "/v1/agent/service/register", json("""
                        {"ID": "n3-w1", "Name": "tarantino-worker", "Address": "10.0.0.3", "Port": 7000,
                         "Meta": {"worker_id": "n3-w1", "node": "n3", "design": "grid"},
                         "Check": {"HTTP": "http://10.0.0.3:7000/health", "Interval": "2s", "Timeout": "1s",
                                   "DeregisterCriticalServiceAfter": "10m"}}""")),
                new Call("PUT", "/v1/agent/service/register", json("""
                        {"ID": "n3-w1-query", "Name": "tarantino-query", "Address": "10.0.0.3", "Port": 7000,
                         "Meta": {"worker_id": "n3-w1", "node": "n3", "design": "grid"},
                         "Check": {"HTTP": "http://10.0.0.3:7000/ready/query", "Interval": "2s", "Timeout": "1s",
                                   "DeregisterCriticalServiceAfter": "10m"}}"""))), calls);
    }

    @Test
    void deregistersBothServicesWhenItStops() throws IOException {
        List<Call> calls = fakeAgent(new AtomicInteger());

        ConsulRegistration.of(config(Optional.of(agentUrl()))).orElseThrow().deregister();

        assertEquals(List.of("/v1/agent/service/deregister/n3-w1", "/v1/agent/service/deregister/n3-w1-query"),
                calls.stream().map(Call::path).toList());
    }

    @Test
    @Timeout(AT_MOST_SECONDS)
    void retriesUntilTheAgentAnswers() throws IOException {
        List<Call> calls = fakeAgent(new AtomicInteger(1));

        ConsulRegistration.of(config(Optional.of(agentUrl()))).orElseThrow().register();

        assertEquals(List.of("n3-w1", "n3-w1", "n3-w1-query"),
                calls.stream().map(call -> call.body().get("ID").asText()).toList());
    }

    @Test
    void registersNothingWithoutAnAgent() {
        assertTrue(ConsulRegistration.of(config(Optional.empty())).isEmpty());
    }

    private List<Call> fakeAgent(AtomicInteger failuresLeft) throws IOException {
        List<Call> calls = new CopyOnWriteArrayList<>();
        agent = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), ANY_PORT), NO_BACKLOG);
        agent.createContext("/", exchange -> answer(exchange, calls, failuresLeft));
        agent.start();
        return calls;
    }

    private static void answer(HttpExchange exchange, List<Call> calls, AtomicInteger failuresLeft) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        calls.add(new Call(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), body.isEmpty() ? null : json(body)));
        exchange.sendResponseHeaders(failuresLeft.getAndDecrement() > 0 ? UNAVAILABLE : OK, NO_BODY);
        exchange.close();
    }

    private String agentUrl() {
        return "http://%s:%d".formatted(agent.getAddress().getHostString(), agent.getAddress().getPort());
    }

    private static JsonNode json(String text) {
        try {
            return TarantinoJson.mapper().readTree(text);
        } catch (IOException e) {
            throw new IllegalArgumentException(text, e);
        }
    }

    private static TarantinoConfig config(Optional<String> agentUrl) {
        Map<String, String> environment = new HashMap<>(Map.of(
                "TARANTINO_NODE", "n3",
                "TARANTINO_ADVERTISE_HOST", HOST,
                "TARANTINO_PORT", String.valueOf(PORT),
                "TARANTINO_CHECK_SECONDS", "2",
                "TARANTINO_INDEX_DESIGN", "grid"));
        agentUrl.ifPresent(url -> environment.put("TARANTINO_CONSUL", url));
        return TarantinoConfig.from(environment, TarantinoService.WORKER);
    }

    private record Call(String method, String path, JsonNode body) {
    }
}
