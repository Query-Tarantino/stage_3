package org.ulpgc.tarantino.control.adapters.mongo;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.model.WorkerRegistration;
import org.ulpgc.tarantino.common.mongo.BookStates;
import org.ulpgc.tarantino.common.mongo.IndexState;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.NoGenerationPointerException;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.set;

class MongoStatusCountsTest {

    private static final Duration WORKER_TIMEOUT = Duration.ofSeconds(10);

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @Test
    void countsTheBooksInEachStateThatHasAny() {
        List.of(1342, 84, 11).forEach(new BookStates(database())::create);
        database().getCollection(MongoCollections.BOOK_STATES).updateOne(Filters.eq(MongoFields.ID, 11),
                set(new Document(MongoFields.STATUS, BookStatus.PUBLISHED.name())));

        assertEquals(Map.of(BookStatus.QUEUED, 2L, BookStatus.PUBLISHED, 1L), counts().booksByStatus());
    }

    @Test
    void readsTheCurrentGeneration() {
        new IndexState(database()).createPointer(IndexDesign.LOCAL);

        assertEquals(1, counts().currentGeneration());
    }

    @Test
    void namesTheLeaderOnlyWhileItsLeaseIsLive() {
        database().getCollection(MongoCollections.CLUSTER_STATE).insertOne(new Document(MongoFields.ID, MongoCollections.CONTROL_LEADER)
                .append(MongoFields.HOLDER, "control-n1").append(MongoFields.TERM, 1)
                .append(MongoFields.LEASE_UNTIL, Date.from(Instant.now().plus(Duration.ofMinutes(1)))));
        assertEquals(Optional.of("control-n1"), counts().leader());

        database().getCollection(MongoCollections.CLUSTER_STATE).updateOne(Filters.eq(MongoFields.ID, MongoCollections.CONTROL_LEADER),
                new Document("$set", new Document(MongoFields.LEASE_UNTIL, Date.from(Instant.now().minus(Duration.ofMinutes(1))))));
        assertEquals(Optional.empty(), counts().leader());
    }

    @Test
    void countsOnlyTheWorkersThatBeatWithinTheTimeout() {
        WorkerRegistry registry = new WorkerRegistry(database());
        List.of("n1", "n2").forEach(node -> registry.register(new WorkerRegistration(new WorkerIdentity(node + "-w1", node), node, 7000,
                "local", Map.of(), "-", List.of())));
        database().getCollection(MongoCollections.WORKERS).updateOne(Filters.eq(MongoFields.ID, "n2-w1"),
                new Document("$set", new Document(MongoFields.HEARTBEAT_AT, Date.from(Instant.now().minus(Duration.ofMinutes(1))))));

        assertEquals(1, counts().workersAlive());
    }

    @Test
    void hasNoGenerationUntilThePointerExists() {
        assertThrows(NoGenerationPointerException.class, () -> counts().currentGeneration());
    }

    private MongoStatusCounts counts() {
        return new MongoStatusCounts(database(), WORKER_TIMEOUT);
    }

    private MongoDatabase database() {
        return MongoDatabases.database(mongo.uri());
    }
}
