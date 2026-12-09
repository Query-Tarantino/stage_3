package org.ulpgc.tarantino.bench.index;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MongoPublishedPostingsTest {

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @Test
    void sumsThePostingCountOfThePublishedBatchesOfTheCurrentGenerationOnly() {
        MongoDatabase database = MongoDatabases.database(mongo.uri());
        database.getCollection(MongoCollections.INDEX_STATE)
                .insertOne(new Document(MongoFields.ID, MongoCollections.CURRENT).append(MongoFields.GENERATION, 2));
        batch(database, 2, BatchStatus.PUBLISHED, 1_200);
        batch(database, 2, BatchStatus.PUBLISHED, 800);
        batch(database, 2, BatchStatus.WRITING, 500);
        batch(database, 2, BatchStatus.ABANDONED, 300);
        batch(database, 1, BatchStatus.PUBLISHED, 9_000);

        assertEquals(2_000, new MongoPublishedPostings(database).count());
    }

    @Test
    void countsNothingBeforeTheFirstPublishedBatch() {
        MongoDatabase database = MongoDatabases.database(mongo.uri());
        database.getCollection(MongoCollections.INDEX_STATE)
                .insertOne(new Document(MongoFields.ID, MongoCollections.CURRENT).append(MongoFields.GENERATION, 1));

        assertEquals(0, new MongoPublishedPostings(database).count());
    }

    private static void batch(MongoDatabase database, int generation, BatchStatus status, int postingCount) {
        database.getCollection(MongoCollections.batches(generation))
                .insertOne(new Document(MongoFields.STATUS, status.name()).append(MongoFields.POSTING_COUNT, postingCount));
    }
}
