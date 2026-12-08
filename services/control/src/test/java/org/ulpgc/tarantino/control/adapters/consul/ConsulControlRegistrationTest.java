package org.ulpgc.tarantino.control.adapters.consul;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsulControlRegistrationTest {

    private static final String CONSUL_IMAGE = "hashicorp/consul:1.22.5";
    private static final int CONSUL_PORT = 8500;
    private static final int AT_MOST_SECONDS = 120;
    private static final int OK = 200;
    private static final int UNAVAILABLE = 503;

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

    @Test
    @Timeout(AT_MOST_SECONDS)
    void thePinnedConsulAgentListsTheServiceAndForgetsItOnDeregistration() throws Exception {
        try (GenericContainer<?> consul = new GenericContainer<>(DockerImageName.parse(CONSUL_IMAGE))
                .withCommand("agent", "-dev", "-client=0.0.0.0")
                .withExposedPorts(CONSUL_PORT)
                .waitingFor(Wait.forHttp("/v1/status/leader").forStatusCode(OK))) {
            consul.start();
            URI agentUri = URI.create("http://%s:%d".formatted(consul.getHost(), consul.getMappedPort(CONSUL_PORT)));
            ConsulControlRegistration registration = ConsulControlRegistration.of(config(Map.of("TARANTINO_CONSUL", agentUri.toString())))
                    .orElseThrow();

            registration.register();
            JsonNode service = get(agentUri, "/v1/agent/services").path("control-n2");
            JsonNode check = get(agentUri, "/v1/agent/checks").path("service:control-n2");
            registration.deregister();

            assertEquals("tarantino-control", service.path("Service").asText());
            assertEquals("10.0.0.12", service.path("Address").asText());
            assertEquals(7004, service.path("Port").asInt());
            assertEquals(Map.of("worker_id", "control-n2", "node", "n2", "design", "grid"),
                    TarantinoJson.mapper().convertValue(service.path("Meta"), Map.class));
            assertEquals("control-n2", check.path("ServiceID").asText());
            assertEquals(0, get(agentUri, "/v1/agent/services").size());
        }
    }

    private static JsonNode get(URI agentUri, String path) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest request = HttpRequest.newBuilder(agentUri.resolve(path)).build();
            return TarantinoJson.mapper().readTree(client.send(request, HttpResponse.BodyHandlers.ofString()).body());
        }
    }

    private void answer(HttpExchange exchange) throws IOException {
        calls.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
        bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        int status = failuresLeft.getAndUpdate(left -> Math.max(0, left - 1)) > 0 ? UNAVAILABLE : OK;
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
