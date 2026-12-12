package org.ulpgc.tarantino.indexer.adapters.mongo;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;

import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MongoFootprintTest {

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @Test
    void measuresTheThreeCollectionsOfALocalIndexAndOnlyTheBatchesOfAGridOne() {
        document(MongoCollections.metadata(1));
        document(MongoCollections.postings(1));
        document(MongoCollections.batches(1));

        long local = MongoFootprint.ofLocalIndex(database()).bytes(1).orElseThrow();
        long batches = MongoFootprint.ofBatches(database()).bytes(1).orElseThrow();

        assertTrue(batches > 0);
        assertTrue(local > batches);
    }

    @Test
    void takesNothingForAGenerationWithoutCollections() {
        assertEquals(OptionalLong.of(0), MongoFootprint.ofLocalIndex(database()).bytes(2));
    }

    private void document(String collection) {
        database().getCollection(collection).insertOne(new Document("term", "pride"));
    }

    private MongoDatabase database() {
        return MongoDatabases.database(mongo.uri());
    }
}
