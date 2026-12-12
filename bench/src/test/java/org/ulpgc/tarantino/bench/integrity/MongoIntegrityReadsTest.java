package org.ulpgc.tarantino.bench.integrity;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MongoIntegrityReadsTest {

    private static final int GENERATION = 1;
    private static final ObjectId FIRST_BATCH = new ObjectId();
    private static final ObjectId SECOND_BATCH = new ObjectId();
    private static final ObjectId ABANDONED_BATCH = new ObjectId();

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    private MongoIntegrityReads reads;

    @BeforeEach
    void storeBooksAndBatches() {
        MongoDatabase database = MongoDatabases.database(mongo.uri());
        database.getCollection(MongoCollections.BOOK_STATES).insertMany(List.of(
                published(11, FIRST_BATCH),
                published(12, SECOND_BATCH),
                published(13, ABANDONED_BATCH),
                book(14, "INDEXING").append("locations", List.of("n1", "n2")),
                book(15, "QUEUED")));
        database.getCollection(MongoCollections.batches(GENERATION)).insertMany(List.of(
                batch(FIRST_BATCH, "PUBLISHED", List.of(11, 12)),
                batch(SECOND_BATCH, "PUBLISHED", List.of(12)),
                batch(ABANDONED_BATCH, "ABANDONED", List.of(13))));
        reads = new MongoIntegrityReads(database);
    }

    @Test
    void readsTheBooksWithDocumentsWithTheirDigestAndLocations() {
        assertEquals(List.of(
                new StoredBook(11, "digest-11", List.of("n1")),
                new StoredBook(12, "digest-12", List.of("n1")),
                new StoredBook(13, "digest-13", List.of("n1")),
                new StoredBook(14, "digest-14", List.of("n1", "n2"))), reads.booksWithDocuments());
    }

    @Test
    void listsTheBooksNotPublished() {
        assertEquals(List.of(14, 15), reads.notPublished());
    }

    @Test
    void findsABookInTwoPublishedBatchesOfTheGeneration() {
        assertEquals(List.of(12), reads.inTwoPublishedBatches(GENERATION));
    }

    @Test
    void findsAPublishedBookWhoseBatchIsNotPublished() {
        assertEquals(List.of(13), reads.publishedWithoutPublishedBatch());
    }

    @Test
    void readsTheStatusOfEachBookThatHasOne() {
        assertEquals(Map.of(11, "PUBLISHED", 15, "QUEUED"), reads.statusesOf(List.of(11, 15, 99)));
    }

    @Test
    void readsTheBooksOfEachBatchFoundByItsHexadecimalId() {
        assertEquals(Map.of(FIRST_BATCH.toHexString(), List.of(11, 12)),
                reads.bookIdsOfBatches(GENERATION, List.of(FIRST_BATCH.toHexString(), new ObjectId().toHexString(), "not-an-object-id")));
    }

    @Test
    void listsThePublishedBooks() {
        assertEquals(List.of(11, 12, 13), reads.publishedBooks());
    }

    @Test
    void addsUpTheCountsOfThePublishedBatchesOnly() {
        assertEquals(new PublishedTotals(3000, 15000, 3), reads.publishedTotals(GENERATION));
    }

    @Test
    void aGenerationWithoutPublishedBatchesHasNothing() {
        assertEquals(PublishedTotals.NONE, reads.publishedTotals(GENERATION + 1));
    }

    private static Document published(int bookId, ObjectId batchId) {
        return book(bookId, "PUBLISHED").append("locations", List.of("n1")).append("batch_id", batchId).append("generation", GENERATION);
    }

    private static Document book(int bookId, String status) {
        return new Document("_id", bookId).append("status", status).append("sha256", "digest-" + bookId);
    }

    private static Document batch(ObjectId batchId, String status, List<Integer> bookIds) {
        return new Document("_id", batchId).append("status", status).append("book_ids", bookIds)
                .append("term_count", 1000 * bookIds.size()).append("posting_count", 5000 * bookIds.size());
    }
}
