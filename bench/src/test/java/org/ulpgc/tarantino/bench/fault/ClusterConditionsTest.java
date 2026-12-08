package org.ulpgc.tarantino.bench.fault;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClusterConditionsTest {

    private static final Instant NOW = Instant.parse("2026-12-09T10:05:00Z");
    private static final String VERSION = "g1-b28-3f2a9c1e";

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @TempDir
    Path workload;

    private HttpServer cluster;
    private HttpClient client;
    private OperationsApi operations;
    private String secondWorkerReadiness;
    private long underReplicated;

    @BeforeEach
    void start() throws IOException {
        cluster = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        int port = cluster.getAddress().getPort();
        cluster.createContext("/index/status", exchange -> answer(exchange, 200, "{\"index_version\":\"" + VERSION + "\"}"));
        cluster.createContext("/control/status", exchange -> answer(exchange, 200, "{\"under_replicated\":" + underReplicated + "}"));
        cluster.createContext("/control/workers", exchange -> answer(exchange, 200, "{\"workers\":["
                + worker("n1-w1", true, "[\"crawler\",\"indexer\",\"query\"]", port) + ","
                + worker("n3-w1", false, "[\"crawler\",\"indexer\",\"query\"]", port) + ","
                + worker("n2-w1", true, "[\"crawler\",\"indexer\"]", port) + "]}"));
        cluster.createContext("/ready/query", exchange -> answer(exchange, 200, secondWorkerReadiness));
        cluster.start();
        client = HttpClient.newHttpClient();
        operations = new OperationsApi(URI.create("http://localhost:" + port), client, Duration.ofSeconds(2));
    }

    @AfterEach
    void stop() {
        cluster.stop(0);
        client.close();
    }

    @Test
    void asksOnlyTheAliveWorkersWithTheRoleQueryForTheIndexVersionOfTheCluster() {
        secondWorkerReadiness = "{\"ready\":true,\"index_version\":\"" + VERSION + "\"}";
        assertEquals(Optional.empty(), new ReadyWorkers(operations).unmetAt(NOW));

        secondWorkerReadiness = "{\"ready\":true,\"index_version\":\"g1-b27-0a1b2c3d\"}";
        assertEquals(Optional.of("[n1-w1] are not ready on " + VERSION), new ReadyWorkers(operations).unmetAt(NOW));
    }

    @Test
    void holdsOnlyWithoutUnderReplicatedBooks() {
        underReplicated = 3;
        assertEquals(Optional.of("3 books are under-replicated"), new ReplicatedDocuments(operations).unmetAt(NOW));

        underReplicated = 0;
        assertEquals(Optional.empty(), new ReplicatedDocuments(operations).unmetAt(NOW));
    }

    @Test
    void countsTheBooksOfBothTranchesThatArePublished() throws IOException {
        Files.writeString(workload.resolve("tranche1_ids.txt"), "11\n84\n");
        Files.writeString(workload.resolve("tranche2_ids.txt"), "1342\n");
        state(11, BookStatus.PUBLISHED);
        state(84, BookStatus.PUBLISHED);
        state(1342, BookStatus.INDEXING);
        PublishedTranches tranches = new PublishedTranches(MongoDatabases.database(mongo.uri()), PublishedTranches.bookIdsOf(workload, PublishedTranches.BOTH_TRANCHES));

        assertEquals(Optional.of("2 of the 3 books of the tranches are PUBLISHED"), tranches.unmetAt(NOW));
    }

    private void state(int bookId, BookStatus status) {
        MongoDatabases.database(mongo.uri()).getCollection(MongoCollections.BOOK_STATES)
                .insertOne(new Document(MongoFields.ID, bookId).append(MongoFields.STATUS, status.name()));
    }

    private static String worker(String workerId, boolean alive, String roles, int port) {
        return "{\"worker_id\":\"" + workerId + "\",\"host\":\"localhost\",\"port\":" + port + ",\"alive\":" + alive
                + ",\"roles_assigned\":" + roles + "}";
    }

    private static void answer(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
