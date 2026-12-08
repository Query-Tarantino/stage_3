package org.ulpgc.tarantino.bench.held;

import com.mongodb.client.MongoDatabase;
import com.sun.net.httpserver.HttpServer;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.held.HeldWork.HeldBatch;
import org.ulpgc.tarantino.bench.held.HeldWork.HeldBook;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeldToolTest {

    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");
    private static final Instant LEASE_UNTIL = Instant.parse("2026-12-09T10:00:15Z");
    private static final String WORKERS = "{\"workers\": ["
            + "{\"worker_id\": \"n1-w1\", \"node\": \"n1\", \"host\": \"10.0.0.11\", \"port\": 7000, \"alive\": true, "
            + "\"roles_assigned\": [\"crawler\", \"indexer\", \"query\"], \"roles_active\": [\"crawler\", \"indexer\", \"query\"], \"assignment\": 1},"
            + "{\"worker_id\": \"n3-w1\", \"node\": \"n3\", \"host\": \"10.0.0.13\", \"port\": 7000, \"alive\": true, "
            + "\"roles_assigned\": [\"crawler\"], \"roles_active\": [\"crawler\"], \"assignment\": 2},"
            + "{\"worker_id\": \"n3-w2\", \"node\": \"n3\", \"host\": \"10.0.0.13\", \"port\": 7001, \"alive\": true, "
            + "\"roles_assigned\": [\"indexer\"], \"roles_active\": [\"indexer\"], \"assignment\": 2}]}";

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    private HttpServer control;

    @BeforeEach
    void startControl() throws IOException {
        control = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        control.createContext("/control/workers", exchange -> {
            byte[] body = WORKERS.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        control.start();
    }

    @AfterEach
    void stopControl() {
        control.stop(0);
    }

    @Test
    void keepsOnlyTheWorkOfTheWorkersOfTheNodesAboutToStop() throws Exception {
        book(1342, BookStatus.DOWNLOADING, "n3-w1");
        book(84, BookStatus.DOWNLOADING, "n1-w1");
        book(11, BookStatus.QUEUED, null);
        ObjectId heldBatch = batch(1, BatchStatus.WRITING, "n3-w2");
        batch(1, BatchStatus.WRITING, "n1-w1");
        batch(1, BatchStatus.PUBLISHED, "n3-w2");
        ObjectId rebuildBatch = batch(2, BatchStatus.WRITING, "n3-w1");
        indexing(9, heldBatch);
        indexing(7, heldBatch);

        HeldWork held = hold(List.of("n3"));

        assertEquals(List.of("n3-w1", "n3-w2"), held.workers().stream().map(HeldWork.HeldWorker::workerId).toList());
        assertEquals(List.of(new HeldBook(1342, "n3-w1", "claim-1342", LEASE_UNTIL)), held.books());
        assertEquals(List.of(new HeldBatch(heldBatch.toHexString(), 1, "n3-w2", "claim-" + heldBatch, LEASE_UNTIL, List.of(7, 9)),
                new HeldBatch(rebuildBatch.toHexString(), 2, "n3-w1", "claim-" + rebuildBatch, LEASE_UNTIL, List.of())), held.batches());
        assertEquals(NOW, held.heldAt());
    }

    @Test
    void writesHeldJsonInSnakeCaseInTheRunDirectory(@TempDir Path runDirectory) throws Exception {
        book(1342, BookStatus.DOWNLOADING, "n3-w1");

        Path file = hold(List.of("n3")).writeTo(runDirectory);

        assertEquals(runDirectory.resolve("held.json"), file);
        String json = Files.readString(file);
        assertTrue(json.startsWith("{\"held_at\":\"2026-12-09T10:00:00Z\",\"nodes\":[\"n3\"],\"workers\":[{\"worker_id\":\"n3-w1\""));
        assertTrue(json.contains("\"books\":[{\"book_id\":1342,\"owner\":\"n3-w1\",\"claim_id\":\"claim-1342\",\"lease_until\":\"2026-12-09T10:00:15Z\"}]"));
    }

    @Test
    void refusesANodeWithNoWorkerInsteadOfSavingNothing() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> hold(List.of("n3", "N4")));

        assertEquals("control lists no worker on [N4]", refused.getMessage());
    }

    @Test
    void refusesACallWithoutNodes() {
        assertEquals(2, HeldTool.run(List.of("benchmarks/runs/x", "http://localhost:8081")));
    }

    private HeldWork hold(List<String> nodes) throws Exception {
        ControlWorkers workers = new ControlWorkers(URI.create("http://localhost:" + control.getAddress().getPort()), Duration.ofSeconds(5));
        return HeldTool.hold(workers, database(), nodes, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void book(int bookId, BookStatus status, String owner) {
        Document state = new Document(MongoFields.ID, bookId).append(MongoFields.STATUS, status.name());
        if (owner != null) {
            state.append(MongoFields.OWNER, owner).append(MongoFields.CLAIM_ID, "claim-" + bookId)
                    .append(MongoFields.LEASE_UNTIL, Date.from(LEASE_UNTIL));
        }
        database().getCollection(MongoCollections.BOOK_STATES).insertOne(state);
    }

    private void indexing(int bookId, ObjectId batchId) {
        database().getCollection(MongoCollections.BOOK_STATES).insertOne(new Document(MongoFields.ID, bookId)
                .append(MongoFields.STATUS, BookStatus.INDEXING.name()).append(MongoFields.BATCH_ID, batchId));
    }

    private ObjectId batch(int generation, BatchStatus status, String owner) {
        ObjectId batchId = new ObjectId();
        database().getCollection(MongoCollections.batches(generation)).insertOne(new Document(MongoFields.ID, batchId)
                .append(MongoFields.STATUS, status.name()).append(MongoFields.OWNER, owner)
                .append(MongoFields.CLAIM_ID, "claim-" + batchId).append(MongoFields.LEASE_UNTIL, Date.from(LEASE_UNTIL)));
        return batchId;
    }

    private MongoDatabase database() {
        return MongoDatabases.database(mongo.uri());
    }
}
