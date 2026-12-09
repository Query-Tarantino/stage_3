package org.ulpgc.tarantino.bench.trial;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpReadyClusterTest {

    private static final String VERSION = "g1-b12-3f2a9c1e";
    private static final Answer NOT_FOUND = new Answer(404, "{}");

    private final Map<String, Answer> gatewayAnswers = new ConcurrentHashMap<>();
    private final Map<String, Answer> workerAnswers = new ConcurrentHashMap<>();
    private HttpServer gateway;
    private HttpServer worker;

    @BeforeEach
    void startServers() throws IOException {
        gateway = server(gatewayAnswers);
        worker = server(workerAnswers);
    }

    @AfterEach
    void stopServers() {
        gateway.stop(0);
        worker.stop(0);
    }

    @Test
    void listsTheAliveWorkersAtTheirOwnAddressAndWhetherTheyRunQuery() {
        gatewayAnswers.put("/control/workers", new Answer(200, """
                {"workers": [
                  {"worker_id": "n1-w1", "host": "localhost", "port": %d, "alive": true, "roles_active": ["crawler", "query"]},
                  {"worker_id": "n2-w1", "host": "localhost", "port": 7000, "alive": true, "roles_active": ["indexer"]},
                  {"worker_id": "n3-w1", "host": "localhost", "port": 7000, "alive": false, "roles_active": ["query"]}]}
                """.formatted(worker.getAddress().getPort())));

        assertEquals(List.of(queryWorker(), new TrialWorker("n2-w1", false, URI.create("http://localhost:7000"))),
                cluster().workers());
    }

    @Test
    void readsTheIndexVersionOfTheStatusAndOfAReadyInstanceOnly() {
        gatewayAnswers.put("/index/status", new Answer(200, "{\"design\": \"grid\", \"index_version\": \"" + VERSION + "\"}"));
        workerAnswers.put("/ready/query", new Answer(503, "{\"ready\": false, \"index_version\": \"" + VERSION + "\"}"));

        assertEquals(Optional.of(VERSION), cluster().indexVersion());
        assertEquals(Optional.empty(), cluster().readyOn(queryWorker()));

        workerAnswers.put("/ready/query", new Answer(200, "{\"ready\": true, \"index_version\": \"" + VERSION + "\"}"));

        assertEquals(Optional.of(VERSION), cluster().readyOn(queryWorker()));
    }

    @Test
    void readsTheClusterAsSafeOnlyWhenTheGridSaysSoOrThereIsNoGrid() {
        workerAnswers.put("/internal/placement", new Answer(200, "{\"grid\": {\"cluster_safe\": false}}"));
        assertFalse(cluster().clusterSafe(queryWorker()));

        workerAnswers.put("/internal/placement", new Answer(200, "{\"grid\": {\"cluster_safe\": true}}"));
        assertTrue(cluster().clusterSafe(queryWorker()));

        workerAnswers.put("/internal/placement", new Answer(200, "{\"local\": null, \"grid\": null}"));
        assertTrue(cluster().clusterSafe(queryWorker()));
    }

    @Test
    void readsWhatDoesNotAnswerAsNotYet() {
        worker.stop(0);

        assertFalse(cluster().clusterSafe(queryWorker()));
        assertEquals(Optional.empty(), cluster().readyOn(queryWorker()));
        assertEquals(Optional.empty(), cluster().indexVersion());
        assertEquals(List.of(), cluster().workers());
    }

    private HttpReadyCluster cluster() {
        return new HttpReadyCluster(URI.create("http://localhost:" + gateway.getAddress().getPort()));
    }

    private TrialWorker queryWorker() {
        return new TrialWorker("n1-w1", true, URI.create("http://localhost:" + worker.getAddress().getPort()));
    }

    private static HttpServer server(Map<String, Answer> answers) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            Answer answer = answers.getOrDefault(exchange.getRequestURI().getPath(), NOT_FOUND);
            byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(answer.status(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        return server;
    }

    private record Answer(int status, String body) {
    }
}
