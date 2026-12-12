package org.ulpgc.tarantino.query.adapters.mongo;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MongoReadersTest {
    private static final ObjectId PUBLISHED = new ObjectId();
    private static final ObjectId WRITING = new ObjectId();

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @BeforeEach
    void storeOnePublishedAndOneWritingBatch() {
        database().getCollection(MongoCollections.batches(1)).insertMany(List.of(
                new Document(MongoFields.ID, PUBLISHED)
                        .append(MongoFields.STATUS, BatchStatus.PUBLISHED.name())
                        .append(MongoFields.BOOK_IDS, List.of(84, 1342)),
                new Document(MongoFields.ID, WRITING)
                        .append(MongoFields.STATUS, BatchStatus.WRITING.name())
                        .append(MongoFields.BOOK_IDS, List.of())));
    }

    @Test
    void listsOnlyThePublishedBatchesAndTheirBooks() {
        MongoPublishedBatches batches = new MongoPublishedBatches(database());
        assertEquals(List.of(PUBLISHED.toHexString()), batches.publishedBatchIds(1));
        assertEquals(
                Map.of(PUBLISHED.toHexString(), List.of(84, 1342)),
                batches.bookIds(1, List.of(PUBLISHED.toHexString(), WRITING.toHexString())));
    }

    @Test
    void listsPublishedBatchesEvenWhenPublishedAtDatesAreOutOfOrder() {
        ObjectId laterBatchWithEarlierDate = new ObjectId();
        database().getCollection(MongoCollections.batches(1)).insertOne(
                new Document(MongoFields.ID, laterBatchWithEarlierDate)
                        .append(MongoFields.STATUS, BatchStatus.PUBLISHED.name())
                        .append(MongoFields.BOOK_IDS, List.of(11))
                        .append(MongoFields.PUBLISHED_AT, Date.from(Instant.parse("2026-01-01T00:00:00Z"))));
        MongoPublishedBatches batches = new MongoPublishedBatches(database());
        assertEquals(
                Set.of(PUBLISHED.toHexString(), laterBatchWithEarlierDate.toHexString()),
                Set.copyOf(batches.publishedBatchIds(1)));
    }

    @Test
    void marksCurrentGenerationDegradedOnceAcrossTwoConcurrentWritersAndIgnoresStaleGeneration() throws Exception {
        database().getCollection(MongoCollections.INDEX_STATE).insertOne(
                new Document(MongoFields.ID, MongoCollections.CURRENT)
                        .append(MongoFields.GENERATION, 1)
                        .append(MongoFields.DEGRADED_AT, null));
        MongoPublishedBatches batches = new MongoPublishedBatches(database());

        CyclicBarrier barrier = new CyclicBarrier(2);
        boolean firstWon;
        boolean secondWon;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Boolean> first = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return batches.markDegraded(1);
            });
            Future<Boolean> second = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return batches.markDegraded(1);
            });
            firstWon = first.get(5, TimeUnit.SECONDS);
            secondWon = second.get(5, TimeUnit.SECONDS);
        }

        assertTrue(firstWon ^ secondWon);
        Document marked = database().getCollection(MongoCollections.INDEX_STATE)
                .find(new Document(MongoFields.ID, MongoCollections.CURRENT))
                .first();
        assertNotNull(marked);
        Date initialDegradedAt = marked.getDate(MongoFields.DEGRADED_AT);
        assertNotNull(initialDegradedAt);
        assertFalse(batches.markDegraded(1));
        assertEquals(
                initialDegradedAt,
                database().getCollection(MongoCollections.INDEX_STATE)
                        .find(new Document(MongoFields.ID, MongoCollections.CURRENT))
                        .first()
                        .getDate(MongoFields.DEGRADED_AT));

        database().getCollection(MongoCollections.INDEX_STATE).updateOne(
                new Document(MongoFields.ID, MongoCollections.CURRENT),
                new Document("$set", new Document(MongoFields.GENERATION, 2).append(MongoFields.DEGRADED_AT, null)));

        assertFalse(batches.markDegraded(1));
        Document switched = database().getCollection(MongoCollections.INDEX_STATE)
                .find(new Document(MongoFields.ID, MongoCollections.CURRENT))
                .first();
        assertNotNull(switched);
        assertEquals(2, switched.getInteger(MongoFields.GENERATION));
        assertNull(switched.get(MongoFields.DEGRADED_AT));
    }

    private MongoDatabase database() {
        return MongoDatabases.database(mongo.uri());
    }
}