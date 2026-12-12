package org.ulpgc.tarantino.common.mongo;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MongoIndexesTest {

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @Test
    void ensuresTheStateIndexesAgainWithoutChanges() {
        MongoDatabase database = MongoDatabases.database(mongo.uri());

        MongoIndexes.ensureStateIndexes(database);
        MongoIndexes.ensureStateIndexes(database);

        assertEquals(Set.of("{_id: 1}", "{status: 1, enqueued_at: 1}", "{status: 1, lease_until: 1}", "{batch_id: 1}",
                "{generation: 1, status: 1}", "{locations: 1, status: 1}"), keys(database, MongoCollections.BOOK_STATES));
        assertEquals(Set.of("{_id: 1}", "{node: 1}", "{heartbeat_at: 1}"), keys(database, MongoCollections.WORKERS));
    }

    @Test
    void ensuresTheBatchIndexesOfAGenerationAgainWithoutChanges() {
        MongoDatabase database = MongoDatabases.database(mongo.uri());

        MongoIndexes.ensureBatchIndexes(database, 2);
        MongoIndexes.ensureBatchIndexes(database, 2);

        assertEquals(Set.of("{_id: 1}", "{status: 1, lease_until: 1}"), keys(database, MongoCollections.batches(2)));
        assertFalse(collections(database).contains(MongoCollections.postings(2)));
        assertFalse(collections(database).contains(MongoCollections.metadata(2)));
    }

    @Test
    void ensuresThePostingsIndexesOfAGenerationAgainWithoutChanges() {
        MongoDatabase database = MongoDatabases.database(mongo.uri());

        MongoIndexes.ensurePostingsIndexes(database, 2);
        MongoIndexes.ensurePostingsIndexes(database, 2);

        assertEquals(Set.of("{_id: 1}", "{term: 1, batch_id: 1}", "{batch_id: 1}"), keys(database, MongoCollections.postings(2)));
        assertTrue(indexes(database, MongoCollections.postings(2)).stream()
                .anyMatch(index -> index.getBoolean("unique", false) && index.get("key", Document.class).containsKey("term")));
        assertFalse(collections(database).contains(MongoCollections.metadata(2)));
    }

    private static Set<String> keys(MongoDatabase database, String collection) {
        return indexes(database, collection).stream()
                .map(index -> index.get("key", Document.class).entrySet().stream()
                        .map(field -> field.getKey() + ": " + field.getValue())
                        .collect(Collectors.joining(", ", "{", "}")))
                .collect(Collectors.toSet());
    }

    private static Set<String> collections(MongoDatabase database) {
        return database.listCollectionNames().into(new HashSet<>());
    }

    private static List<Document> indexes(MongoDatabase database, String collection) {
        return database.getCollection(collection).listIndexes().into(new ArrayList<>());
    }
}
