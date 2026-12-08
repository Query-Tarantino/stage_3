package org.ulpgc.tarantino.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkerTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final Duration DEADLINE = Duration.ofSeconds(20);
    private static final Duration BEAT = Duration.ofSeconds(1);
    private static final int FIRST_TEST_PORT = 20_000;
    private static final int TEST_PORTS = 10_000;
    private static final int PORT_ATTEMPTS = 100;
    private static final int NO_PORT = -1;

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @TempDir
    Path datalake;

    private Worker worker;

    @AfterEach
    void stop() {
        if (worker != null) {
            worker.close();
        }
    }

    @Test
    void startsItsFirstRolesAndBeatsInTheRegistryWithItsAddress() throws Exception {
        int port = freePort();
        worker = Worker.start(config(port));

        assertEquals(200, health(port));
        assertEquals(List.of(new WorkerAddress("n1-w1", "n1", LOOPBACK, port)),
                new WorkerRegistry(MongoDatabases.database(mongo.uri())).alive(Duration.ofSeconds(10)));
        assertTrue(within(() -> List.of("indexer").equals(registered().getList(MongoFields.ROLES_ACTIVE, String.class))));
    }

    @Test
    void registersAgainOnItsNextBeatWhenItsDocumentIsGone() throws Exception {
        worker = Worker.start(config(freePort()));

        workers().deleteMany(new Document());

        assertTrue(within(() -> registered() != null));
        assertEquals(List.of("indexer"), registered().getList(MongoFields.ROLES_ASSIGNED, String.class));
    }

    @Test
    void startsTheRolesAssignedSinceItRegisteredBeforeNotThoseOfItsVariable() throws Exception {
        workers().insertOne(new Document(MongoFields.ID, "n1-w1").append(MongoFields.ROLES_ASSIGNED, List.of())
                .append(MongoFields.ASSIGNMENT, 2));

        worker = Worker.start(config(freePort()));

        Thread.sleep(BEAT.multipliedBy(3));
        assertEquals(List.of(), registered().getList(MongoFields.ROLES_ACTIVE, String.class));
        assertEquals(2, registered().getInteger(MongoFields.ASSIGNMENT));
    }

    @Test
    void anAssignmentThatChangesWhileItRunsMovesItsRolesWithoutARestart() throws Exception {
        worker = Worker.start(config(freePort()));
        assertTrue(within(() -> List.of("indexer").equals(activeRoles())));
        Date startedAt = registered().getDate(MongoFields.STARTED_AT);

        assign(List.of(), 2);
        assertTrue(within(() -> List.of().equals(activeRoles())));

        assign(List.of("indexer"), 3);
        assertTrue(within(() -> List.of("indexer").equals(activeRoles())));
        assertEquals(startedAt, registered().getDate(MongoFields.STARTED_AT));
    }

    @Test
    void startsTheRoleCrawlerWhenItIsAssigned() throws Exception {
        worker = Worker.start(config(freePort()));
        assertTrue(within(() -> List.of("indexer").equals(activeRoles())));

        assign(List.of("crawler", "indexer"), 2);

        assertTrue(within(() -> List.of("crawler", "indexer").equals(activeRoles())));
    }

    @Test
    void startsTheRoleQueryWhenItIsAssignedAndUpdatesReadyQuery() throws Exception {
        int port = freePort();
        worker = Worker.start(config(port));
        assertTrue(within(() -> List.of("indexer").equals(activeRoles())));
        assertEquals(503, readyQuery(port));

        assign(List.of("crawler", "indexer", "query"), 2);
        assertTrue(within(() -> List.of("crawler", "indexer", "query").equals(activeRoles())));
        assertTrue(within(() -> {
            try {
                return readyQuery(port) == 200;
            } catch (IOException | InterruptedException ignored) {
                return false;
            }
        }));

        assign(List.of("indexer"), 3);
        assertTrue(within(() -> List.of("indexer").equals(activeRoles())));
        assertEquals(503, readyQuery(port));
    }

    @Test
    void answersWhatItHoldsOnItsPlacementRoute() throws Exception {
        int port = freePort();
        worker = Worker.start(config(port));

        JsonNode placement = placement(port);

        assertEquals(List.of("n1-w1", "n1", "local"), List.of(placement.get("worker_id").asText(),
                placement.get("node").asText(), placement.get("design").asText()));
        assertTrue(placement.get("heap_used_mb").asDouble() > 0);
        assertTrue(placement.get("grid").isNull());
        assertEquals(List.of("0", "0"), List.of(placement.get("documents").toString(), placement.get("document_bytes").toString()));
    }

    private void assign(List<String> roles, int number) {
        workers().updateOne(new Document(MongoFields.ID, "n1-w1"), new Document("$set",
                new Document(MongoFields.ROLES_ASSIGNED, roles).append(MongoFields.ASSIGNMENT, number)));
    }

    private List<String> activeRoles() {
        return registered().getList(MongoFields.ROLES_ACTIVE, String.class);
    }

    private TarantinoConfig config(int port) throws IOException {
        int hazelcastPort = freePortOtherThan(port);
        return TarantinoConfig.from(Map.ofEntries(
                Map.entry("TARANTINO_PORT", String.valueOf(port)),
                Map.entry("TARANTINO_MONGO_URI", mongo.uri()),
                Map.entry("TARANTINO_HAZELCAST", LOOPBACK + ":" + hazelcastPort),
                Map.entry("TARANTINO_HAZELCAST_PORT", String.valueOf(hazelcastPort)),
                Map.entry("TARANTINO_HAZELCAST_CLUSTER", "test-" + UUID.randomUUID()),
                Map.entry("TARANTINO_NODE", "n1"),
                Map.entry("TARANTINO_ADVERTISE_HOST", LOOPBACK),
                Map.entry("TARANTINO_ROLES", "indexer"),
                Map.entry("TARANTINO_WORKER_HEARTBEAT_SECONDS", String.valueOf(BEAT.toSeconds())),
                Map.entry("TARANTINO_DATALAKE", datalake.toString()),
                Map.entry("TARANTINO_WORKLOAD", Path.of("..", "workload").toString())), TarantinoService.WORKER);
    }

    private Document registered() {
        return workers().find().first();
    }

    private MongoCollection<Document> workers() {
        return MongoDatabases.database(mongo.uri()).getCollection(MongoCollections.WORKERS);
    }

    private static boolean within(BooleanSupplier condition) throws InterruptedException {
        Instant deadline = Instant.now().plus(DEADLINE);
        while (!condition.getAsBoolean() && Instant.now().isBefore(deadline)) {
            Thread.sleep(Duration.ofMillis(200));
        }
        return condition.getAsBoolean();
    }

    private static int health(int port) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + port + "/health")).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }

    private static int readyQuery(int port) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + port + "/ready/query")).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }

    private static JsonNode placement(int port) throws IOException, InterruptedException {
        URI route = URI.create("http://" + LOOPBACK + ":" + port + PlacementRoutes.PATH + "?" + PlacementRoutes.GC + "=true");
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> answer = client.send(HttpRequest.newBuilder(route).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, answer.statusCode());
            return TarantinoJson.mapper().readTree(answer.body());
        }
    }

    private static int freePort() throws IOException {
        return freePortOtherThan(NO_PORT);
    }

    /**
     * A free port below the ephemeral range of Linux, macOS and Windows, so no outgoing connection of this test, such as
     * one of its Hazelcast member or its MongoDB client, can take it between this check and the worker binding it.
     */
    private static int freePortOtherThan(int takenPort) throws IOException {
        for (int attempt = 0; attempt < PORT_ATTEMPTS; attempt++) {
            int candidate = FIRST_TEST_PORT + ThreadLocalRandom.current().nextInt(TEST_PORTS);
            if (candidate != takenPort && isFree(candidate)) {
                return candidate;
            }
        }
        throw new IOException("No free port from " + FIRST_TEST_PORT + " in " + PORT_ATTEMPTS + " attempts");
    }

    private static boolean isFree(int port) {
        try (ServerSocket socket = new ServerSocket(port)) {
            return socket.isBound();
        } catch (IOException taken) {
            return false;
        }
    }
}
