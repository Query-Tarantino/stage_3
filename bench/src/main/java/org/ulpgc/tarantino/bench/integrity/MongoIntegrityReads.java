package org.ulpgc.tarantino.bench.integrity;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.MongoIterable;
import com.mongodb.client.model.Accumulators;
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.mongo.MongoCollections;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.ulpgc.tarantino.common.mongo.MongoFields.BATCH_ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.BOOK_IDS;
import static org.ulpgc.tarantino.common.mongo.MongoFields.GENERATION;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.LOCATIONS;
import static org.ulpgc.tarantino.common.mongo.MongoFields.POSTING_COUNT;
import static org.ulpgc.tarantino.common.mongo.MongoFields.SHA256;
import static org.ulpgc.tarantino.common.mongo.MongoFields.STATUS;
import static org.ulpgc.tarantino.common.mongo.MongoFields.TERM_COUNT;

/** What {@code bench integrity} reads from {@code book_states} and {@code batches_g<n>} (SPEC §4.3 and §8.5). */
public final class MongoIntegrityReads implements WorkReads {

    static final List<String> WITH_DOCUMENTS =
            Stream.of(BookStatus.DOWNLOADED, BookStatus.INDEXING, BookStatus.PUBLISHED).map(BookStatus::name).toList();
    private static final String FIELD = "$";
    private static final String TIMES = "times";
    private static final String SIZE = "$size";
    private static final int ONCE = 1;

    private final MongoDatabase database;
    private final MongoCollection<Document> states;

    public MongoIntegrityReads(MongoDatabase database) {
        this.database = database;
        this.states = database.getCollection(MongoCollections.BOOK_STATES);
    }

    /** The books in {@code DOWNLOADED}, {@code INDEXING} or {@code PUBLISHED}, by ascending {@code book_id}. */
    public List<StoredBook> booksWithDocuments() {
        return states.find(Filters.in(STATUS, WITH_DOCUMENTS))
                .projection(Projections.include(ID, SHA256, LOCATIONS))
                .sort(Sorts.ascending(ID))
                .map(state -> new StoredBook(state.getInteger(ID), state.getString(SHA256), state.getList(LOCATIONS, String.class, List.of())))
                .into(new ArrayList<>());
    }

    /** Every book in a state other than {@code PUBLISHED}, by ascending {@code book_id}. */
    public List<Integer> notPublished() {
        return ids(states.find(Filters.ne(STATUS, BookStatus.PUBLISHED.name())).projection(Projections.include(ID)).sort(Sorts.ascending(ID)));
    }

    /** The books in two or more {@code PUBLISHED} batches of {@code generation}. */
    public List<Integer> inTwoPublishedBatches(int generation) {
        return ids(batches(generation).aggregate(List.of(
                Aggregates.match(Filters.eq(STATUS, BatchStatus.PUBLISHED.name())),
                Aggregates.unwind(FIELD + BOOK_IDS),
                Aggregates.group(FIELD + BOOK_IDS, Accumulators.sum(TIMES, ONCE)),
                Aggregates.match(Filters.gt(TIMES, ONCE)),
                Aggregates.sort(Sorts.ascending(ID)))));
    }

    /** The {@code PUBLISHED} books whose batch is not a {@code PUBLISHED} batch of their generation. */
    public List<Integer> publishedWithoutPublishedBatch() {
        List<Document> published = states.find(Filters.eq(STATUS, BookStatus.PUBLISHED.name()))
                .projection(Projections.include(ID, BATCH_ID, GENERATION))
                .sort(Sorts.ascending(ID))
                .into(new ArrayList<>());
        Map<Integer, Set<Object>> publishedBatches = published.stream()
                .map(book -> book.getInteger(GENERATION))
                .distinct()
                .collect(Collectors.toMap(generation -> generation, this::publishedBatchIds));
        return published.stream()
                .filter(book -> !publishedBatches.get(book.getInteger(GENERATION)).contains(book.get(BATCH_ID)))
                .map(book -> book.getInteger(ID))
                .toList();
    }

    /** The ids of the {@code PUBLISHED} books, ascending. */
    public List<Integer> publishedBooks() {
        return ids(states.find(Filters.eq(STATUS, BookStatus.PUBLISHED.name())).projection(Projections.include(ID)).sort(Sorts.ascending(ID)));
    }

    /** The summed {@code term_count}, {@code posting_count} and books of the {@code PUBLISHED} batches of {@code generation}. */
    public PublishedTotals publishedTotals(int generation) {
        Document totals = batches(generation).aggregate(List.of(
                Aggregates.match(Filters.eq(STATUS, BatchStatus.PUBLISHED.name())),
                Aggregates.group(null,
                        Accumulators.sum(TERM_COUNT, FIELD + TERM_COUNT),
                        Accumulators.sum(POSTING_COUNT, FIELD + POSTING_COUNT),
                        Accumulators.sum(BOOK_IDS, new Document(SIZE, FIELD + BOOK_IDS))))).first();
        if (totals == null) {
            return PublishedTotals.NONE;
        }
        return new PublishedTotals(totals.get(TERM_COUNT, Number.class).longValue(), totals.get(POSTING_COUNT, Number.class).longValue(),
                totals.get(BOOK_IDS, Number.class).longValue());
    }

    @Override
    public Map<Integer, String> statusesOf(Collection<Integer> bookIds) {
        return states.find(Filters.in(ID, bookIds))
                .projection(Projections.include(ID, STATUS))
                .into(new ArrayList<>()).stream()
                .collect(Collectors.toMap(state -> state.getInteger(ID), state -> state.getString(STATUS)));
    }

    @Override
    public Map<String, List<Integer>> bookIdsOfBatches(int generation, Collection<String> batchIds) {
        List<ObjectId> ids = batchIds.stream().filter(ObjectId::isValid).map(ObjectId::new).toList();
        return batches(generation).find(Filters.in(ID, ids))
                .projection(Projections.include(ID, BOOK_IDS))
                .into(new ArrayList<>()).stream()
                .collect(Collectors.toMap(batch -> batch.getObjectId(ID).toHexString(), batch -> batch.getList(BOOK_IDS, Integer.class, List.of())));
    }

    private Set<Object> publishedBatchIds(int generation) {
        return batches(generation).find(Filters.eq(STATUS, BatchStatus.PUBLISHED.name()))
                .projection(Projections.include(ID))
                .map(batch -> batch.get(ID))
                .into(new ArrayList<>()).stream()
                .collect(Collectors.toSet());
    }

    private MongoCollection<Document> batches(int generation) {
        return database.getCollection(MongoCollections.batches(generation));
    }

    private static List<Integer> ids(MongoIterable<Document> documents) {
        return documents.map(document -> document.getInteger(ID)).into(new ArrayList<>());
    }
}
