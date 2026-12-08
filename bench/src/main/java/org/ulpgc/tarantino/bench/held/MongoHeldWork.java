package org.ulpgc.tarantino.bench.held;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.ulpgc.tarantino.bench.held.HeldWork.HeldBatch;
import org.ulpgc.tarantino.bench.held.HeldWork.HeldBook;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.mongo.MongoCollections;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.StreamSupport;

import static org.ulpgc.tarantino.common.mongo.MongoFields.BATCH_ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.CLAIM_ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.LEASE_UNTIL;
import static org.ulpgc.tarantino.common.mongo.MongoFields.OWNER;
import static org.ulpgc.tarantino.common.mongo.MongoFields.STATUS;

/**
 * The work some workers hold, read from MongoDB (SPEC §4.3): {@code DOWNLOADING} books by their {@code owner}, and
 * {@code WRITING} batches of every generation by theirs, each with the {@code INDEXING} books of that batch.
 */
final class MongoHeldWork {

    private final MongoDatabase database;
    private final MongoCollection<Document> states;

    MongoHeldWork(MongoDatabase database) {
        this.database = database;
        this.states = database.getCollection(MongoCollections.BOOK_STATES);
    }

    List<HeldBook> downloading(Collection<String> owners) {
        return states.find(Filters.and(Filters.eq(STATUS, BookStatus.DOWNLOADING.name()), Filters.in(OWNER, owners)))
                .sort(Sorts.ascending(ID))
                .map(book -> new HeldBook(book.getInteger(ID), book.getString(OWNER), book.getString(CLAIM_ID),
                        book.getDate(LEASE_UNTIL).toInstant()))
                .into(new ArrayList<>());
    }

    List<HeldBatch> writing(Collection<String> owners) {
        return StreamSupport.stream(database.listCollectionNames().spliterator(), false)
                .sorted()
                .flatMap(collection -> batchGeneration(collection).stream().boxed()
                        .flatMap(generation -> writingIn(generation, owners).stream()))
                .toList();
    }

    private List<HeldBatch> writingIn(int generation, Collection<String> owners) {
        return database.getCollection(MongoCollections.batches(generation))
                .find(Filters.and(Filters.eq(STATUS, BatchStatus.WRITING.name()), Filters.in(OWNER, owners)))
                .sort(Sorts.ascending(ID))
                .map(batch -> heldBatch(batch, generation))
                .into(new ArrayList<>());
    }

    private HeldBatch heldBatch(Document batch, int generation) {
        ObjectId batchId = batch.getObjectId(ID);
        return new HeldBatch(batchId.toHexString(), generation, batch.getString(OWNER), batch.getString(CLAIM_ID),
                batch.getDate(LEASE_UNTIL).toInstant(), indexingBooksOf(batchId));
    }

    private List<Integer> indexingBooksOf(ObjectId batchId) {
        return states.find(Filters.and(Filters.eq(STATUS, BookStatus.INDEXING.name()), Filters.eq(BATCH_ID, batchId)))
                .sort(Sorts.ascending(ID))
                .map(book -> book.getInteger(ID))
                .into(new ArrayList<>());
    }

    private static OptionalInt batchGeneration(String collection) {
        OptionalInt generation = MongoCollections.generationOf(collection);
        return generation.isPresent() && MongoCollections.batches(generation.getAsInt()).equals(collection) ? generation : OptionalInt.empty();
    }
}
