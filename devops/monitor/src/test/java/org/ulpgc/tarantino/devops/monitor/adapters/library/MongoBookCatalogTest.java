package org.ulpgc.tarantino.devops.monitor.adapters.library;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;
import org.ulpgc.tarantino.devops.monitor.model.library.BookRecord;

import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MongoBookCatalogTest {

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @Test
    void pagesTheDownloadedBooksInAscendingOrderAndLeavesTheRestOut() {
        MongoDatabases.database(mongo.uri()).getCollection(MongoCollections.BOOK_STATES).insertMany(List.of(
                book(84, "PUBLISHED"), book(11, "DOWNLOADED"), book(1342, "INDEXING"), book(5, "QUEUED"), book(7, "FAILED")));
        MongoBookCatalog catalog = new MongoBookCatalog(mongo::uri);

        List<BookRecord> page = catalog.page(BookRecord.READABLE, 1, 5);

        assertEquals(3, catalog.count(BookRecord.READABLE));
        assertEquals(List.of(84, 1342), page.stream().map(BookRecord::bookId).toList());
        assertEquals(List.of("n2", "n3"), page.getFirst().locations());
        assertEquals(1, catalog.count(Set.of("PUBLISHED")));
        assertEquals("DOWNLOADED", catalog.find(11).orElseThrow().status());
    }

    private static Document book(int bookId, String status) {
        return new Document("_id", bookId).append("status", status).append("sha256", "ab".repeat(32))
                .append("locations", IntStream.of(2, 3).mapToObj(node -> "n" + node).toList());
    }
}
