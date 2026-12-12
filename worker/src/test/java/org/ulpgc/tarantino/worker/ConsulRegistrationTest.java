package org.ulpgc.tarantino.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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

    private static final String CONSUL_IMAGE = "hashicorp/consul:1.22.5";
    private static final int CONSUL_PORT = 8500;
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
    void registersAgainOnlyTheServiceTheAgentNoLongerLists() throws IOException {
        List<Call> calls = fakeAgentListing("""
                {"n3-w1": {"ID": "n3-w1", "Service": "tarantino-worker"}}""");

        ConsulRegistration.of(config(Optional.of(agentUrl()))).orElseThrow().restoreMissing();

        assertEquals(List.of("GET /v1/agent/services", "PUT /v1/agent/service/register n3-w1-query"),
                calls.stream().map(ConsulRegistrationTest::request).toList());
    }

    @Test
    void registersNothingWithoutAnAgent() {
        assertTrue(ConsulRegistration.of(config(Optional.empty())).isEmpty());
    }

    @Test
    @Timeout(AT_MOST_SECONDS)
    void thePinnedConsulAgentListsBothServicesGetsADroppedOneBackAndForgetsThemOnDeregistration() throws Exception {
        try (GenericContainer<?> consul = new GenericContainer<>(DockerImageName.parse(CONSUL_IMAGE))
                .withCommand("agent", "-dev", "-client=0.0.0.0")
                .withExposedPorts(CONSUL_PORT)
                .waitingFor(Wait.forHttp("/v1/status/leader").forStatusCode(OK))) {
            consul.start();
            URI agentUri = URI.create("http://%s:%d".formatted(consul.getHost(), consul.getMappedPort(CONSUL_PORT)));
            TarantinoConfig config = config(Optional.of(agentUri.toString()));
            ConsulRegistration registration = ConsulRegistration.of(config).orElseThrow();

            registration.register();
            put(agentUri, "/v1/agent/service/deregister/n3-w1-query");
            registration.restoreMissing();
            JsonNode services = get(agentUri, "/v1/agent/services");
            JsonNode checks = get(agentUri, "/v1/agent/checks");
            registration.deregister();

            assertEquals(List.of("tarantino-worker", "tarantino-query"),
                    List.of(services.get("n3-w1").get("Service").asText(), services.get("n3-w1-query").get("Service").asText()));
            assertEquals(json("""
                    {"worker_id": "n3-w1", "node": "n3", "design": "grid"}"""), services.get("n3-w1-query").get("Meta"));
            assertEquals(List.of(HOST, String.valueOf(PORT)),
                    List.of(services.get("n3-w1").get("Address").asText(), services.get("n3-w1").get("Port").asText()));
            assertEquals("n3-w1-query", checks.get("service:n3-w1-query").get("ServiceID").asText());
            assertEquals(0, get(agentUri, "/v1/agent/services").size());
        }
    }

    private List<Call> fakeAgent(AtomicInteger failuresLeft) throws IOException {
        List<Call> calls = new CopyOnWriteArrayList<>();
        agent = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), ANY_PORT), NO_BACKLOG);
        agent.createContext("/", exchange -> answer(exchange, calls, failuresLeft));
        agent.start();
        return calls;
    }

    private List<Call> fakeAgentListing(String registered) throws IOException {
        List<Call> calls = new CopyOnWriteArrayList<>();
        agent = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), ANY_PORT), NO_BACKLOG);
        agent.createContext("/", exchange -> {
            if (exchange.getRequestMethod().equals("GET")) {
                calls.add(new Call("GET", exchange.getRequestURI().getPath(), null));
                byte[] listing = registered.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(OK, listing.length);
                exchange.getResponseBody().write(listing);
                exchange.close();
                return;
            }
            answer(exchange, calls, new AtomicInteger());
        });
        agent.start();
        return calls;
    }

    private static void answer(HttpExchange exchange, List<Call> calls, AtomicInteger failuresLeft) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        calls.add(new Call(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), body.isEmpty() ? null : json(body)));
        exchange.sendResponseHeaders(failuresLeft.getAndDecrement() > 0 ? UNAVAILABLE : OK, NO_BODY);
        exchange.close();
    }

    private static String request(Call call) {
        String request = call.method() + " " + call.path();
        return call.body() == null ? request : request + " " + call.body().get("ID").asText();
    }

    private String agentUrl() {
        return "http://%s:%d".formatted(agent.getAddress().getHostString(), agent.getAddress().getPort());
    }

    private static JsonNode get(URI agentUri, String path) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest request = HttpRequest.newBuilder(agentUri.resolve(path)).build();
            return json(client.send(request, HttpResponse.BodyHandlers.ofString()).body());
        }
    }

    private static void put(URI agentUri, String path) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            client.send(HttpRequest.newBuilder(agentUri.resolve(path)).PUT(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.discarding());
        }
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
