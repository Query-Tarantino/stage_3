package org.ulpgc.tarantino.control.adapters.mongo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;
import org.ulpgc.tarantino.common.mongo.TwoAtOnce;
import org.ulpgc.tarantino.control.model.UnderReplicatedBook;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MongoDocumentCopiesTest {

    private static final String DIGEST = "9f2c41e1";
    private static final List<String> NOT_GONE = List.of("n1", "n2", "n4");
    private static final int TWO_COPIES = 2;
    private static final int ANY_NUMBER = 200;
    private static final int BEFORE_EVERY_BOOK = 0;

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @Test
    void findsTheBooksWithFewerCopiesOnNodesNotGoneThanNeeded() {
        book(11, BookStatus.PUBLISHED, List.of("n3", "n1"));
        book(12, BookStatus.DOWNLOADED, List.of("n1", "n2"));
        book(13, BookStatus.INDEXING, List.of("n4"));
        book(14, BookStatus.PUBLISHED, List.of("n3"));
        book(15, BookStatus.QUEUED, List.of("n1"));

        assertEquals(List.of(new UnderReplicatedBook(11, DIGEST, List.of("n3", "n1")), new UnderReplicatedBook(13, DIGEST, List.of("n4"))),
                copies().underReplicated(NOT_GONE, TWO_COPIES, ANY_NUMBER, BEFORE_EVERY_BOOK));
    }

    @Test
    void countsTheBooksWithFewerCopiesOnNodesNotGoneThanNeededEvenWithNone() {
        book(11, BookStatus.PUBLISHED, List.of("n3", "n1"));
        book(12, BookStatus.DOWNLOADED, List.of("n1", "n2"));
        book(13, BookStatus.INDEXING, List.of("n4"));
        book(14, BookStatus.PUBLISHED, List.of("n3"));
        book(15, BookStatus.QUEUED, List.of("n1"));

        assertEquals(3, copies().countUnderReplicated(NOT_GONE, TWO_COPIES));
    }

    @Test
    void takesAtMostTheLimitByAscendingBookId() {
        book(22, BookStatus.PUBLISHED, List.of("n1"));
        book(21, BookStatus.PUBLISHED, List.of("n2"));

        assertEquals(List.of(21), copies().underReplicated(NOT_GONE, TWO_COPIES, 1, BEFORE_EVERY_BOOK).stream().map(UnderReplicatedBook::bookId).toList());
    }

    @Test
    void startsAfterTheGivenBook() {
        book(21, BookStatus.PUBLISHED, List.of("n2"));
        book(22, BookStatus.PUBLISHED, List.of("n1"));
        book(23, BookStatus.PUBLISHED, List.of("n1"));

        assertEquals(List.of(22, 23), copies().underReplicated(NOT_GONE, TWO_COPIES, ANY_NUMBER, 21).stream().map(UnderReplicatedBook::bookId).toList());
    }

    @Test
    void twoAddingTheSameLocationAtOnceLeaveItOnce() throws Exception {
        book(1342, BookStatus.PUBLISHED, List.of("n1"));

        List<Boolean> outcomes = TwoAtOnce.call(() -> copies().addLocation(1342, DIGEST, "n4"));

        assertEquals(List.of(true, true), outcomes);
        assertEquals(List.of("n1", "n4"), locations(1342));
    }

    @Test
    void addsNothingToABookDownloadedAgainWithAnotherDigest() {
        book(1342, BookStatus.PUBLISHED, List.of("n1"));

        assertFalse(copies().addLocation(1342, "another", "n4"));
        assertEquals(List.of("n1"), locations(1342));
    }

    private void book(int bookId, BookStatus status, List<String> locations) {
        states().insertOne(new Document(MongoFields.ID, bookId).append(MongoFields.STATUS, status.name())
                .append(MongoFields.SHA256, DIGEST).append(MongoFields.LOCATIONS, locations));
    }

    private List<String> locations(int bookId) {
        return states().find(Filters.eq(MongoFields.ID, bookId)).first().getList(MongoFields.LOCATIONS, String.class);
    }

    private MongoDocumentCopies copies() {
        return new MongoDocumentCopies(database());
    }

    private MongoCollection<Document> states() {
        return database().getCollection(MongoCollections.BOOK_STATES);
    }

    private MongoDatabase database() {
        return MongoDatabases.database(mongo.uri());
    }
}
