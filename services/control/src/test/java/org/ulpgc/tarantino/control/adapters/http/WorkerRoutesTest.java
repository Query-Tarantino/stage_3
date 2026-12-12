package org.ulpgc.tarantino.control.adapters.http;

import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.http.TarantinoServer;
import org.ulpgc.tarantino.control.model.RegisteredWorker;
import org.ulpgc.tarantino.control.ports.Workers;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkerRoutesTest {

    private static final Map<String, Integer> THREADS = threads();
    private static final RegisteredWorker N1_W1 = new RegisteredWorker("n1-w1", "n1", "10.0.0.11", 7000, THREADS, true,
            List.of("crawler", "indexer", "query"), List.of("crawler", "indexer", "query"), 1,
            Instant.parse("2026-11-21T10:00:00Z"), Instant.parse("2026-11-21T10:06:31Z"));

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private static Map<String, Integer> threads() {
        Map<String, Integer> threads = new LinkedHashMap<>();
        threads.put("http", 250);
        threads.put("downloads", 8);
        threads.put("index", 1);
        threads.put("grid_executor", 8);
        return threads;
    }
    private final List<String> assigned = new CopyOnWriteArrayList<>();
    private Javalin app;

    @BeforeEach
    void start() throws IOException {
        TarantinoConfig config = TarantinoConfig.from(Map.of("TARANTINO_PORT", String.valueOf(freePort())), TarantinoService.CONTROL);
        app = TarantinoServer.start(config, List.of(), new WorkerRoutes(new OneWorker())::register);
    }

    @AfterEach
    void stop() {
        app.stop();
        client.close();
    }

    @Test
    void listsTheWorkersInSnakeCaseAsSection65Shows() throws IOException, InterruptedException {
        HttpResponse<String> response = send("GET", "/control/workers", null);

        assertEquals(200, response.statusCode());
        assertEquals("{\"workers\":[{\"worker_id\":\"n1-w1\",\"node\":\"n1\",\"host\":\"10.0.0.11\",\"port\":7000,"
                + "\"threads\":{\"http\":250,\"downloads\":8,\"index\":1,\"grid_executor\":8},\"alive\":true,"
                + "\"roles_assigned\":[\"crawler\",\"indexer\",\"query\"],\"roles_active\":[\"crawler\",\"indexer\",\"query\"],"
                + "\"assignment\":1,\"started_at\":\"2026-11-21T10:00:00Z\",\"heartbeat_at\":\"2026-11-21T10:06:31Z\"}]}", response.body());
    }

    @Test
    void assignsTheRolesAndAnswersTheWorkerWithItsNewAssignment() throws IOException, InterruptedException {
        HttpResponse<String> response = send("PUT", "/control/workers/n1-w1/roles", "{\"roles\": [\"crawler\", \"query\"]}");

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("\"roles_assigned\":[\"crawler\",\"query\"]"));
        assertTrue(response.body().contains("\"assignment\":2"));
        assertEquals(List.of("n1-w1 [crawler, query]"), assigned);
    }

    @Test
    void acceptsTheEmptyAssignment() throws IOException, InterruptedException {
        assertEquals(200, send("PUT", "/control/workers/n1-w1/roles", "{\"roles\": []}").statusCode());
        assertEquals(List.of("n1-w1 []"), assigned);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"roles\": [\"gateway\"]}", "{\"roles\": [\"query\", \"query\"]}", "{\"roles\": \"query\"}",
            "{\"roles\": [1]}", "{\"roles\": [null]}", "{}", "{\"roles\": [], \"force\": true}", "[\"query\"]", "not json", ""})
    void refusesAnyOtherBodyWithoutAssigning(String body) throws IOException, InterruptedException {
        HttpResponse<String> response = send("PUT", "/control/workers/n1-w1/roles", body);

        assertEquals(400, response.statusCode());
        assertTrue(response.body().contains("\"code\":\"INVALID_PARAMETER\""));
        assertTrue(response.body().contains("\"parameter\":\"roles\""));
        assertEquals(List.of(), assigned);
    }

    @Test
    void answersWorkerNotFoundForAWorkerThatNeverRegistered() throws IOException, InterruptedException {
        HttpResponse<String> response = send("PUT", "/control/workers/n9-w1/roles", "{\"roles\": [\"query\"]}");

        assertEquals(404, response.statusCode());
        assertTrue(response.body().contains("\"code\":\"WORKER_NOT_FOUND\""));
    }

    private HttpResponse<String> send(String method, String path, String body) throws IOException, InterruptedException {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + app.port() + path)).method(method, publisher).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    /** The registry of one worker, {@code n1-w1}, that records each assignment it is given. */
    private final class OneWorker implements Workers {

        @Override
        public List<RegisteredWorker> all() {
            return List.of(N1_W1);
        }

        @Override
        public Optional<RegisteredWorker> assign(String workerId, List<String> roles) {
            if (!workerId.equals(N1_W1.workerId())) {
                return Optional.empty();
            }
            assigned.add(workerId + " " + roles);
            return Optional.of(new RegisteredWorker(workerId, N1_W1.node(), N1_W1.host(), N1_W1.port(), THREADS, true, roles, N1_W1.rolesActive(),
                    N1_W1.assignment() + 1, N1_W1.startedAt(), N1_W1.heartbeatAt()));
        }
    }
}
