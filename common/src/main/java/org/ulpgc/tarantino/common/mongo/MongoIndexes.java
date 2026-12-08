package org.ulpgc.tarantino.common.mongo;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexModel;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;

import java.util.List;

import static org.ulpgc.tarantino.common.mongo.MongoFields.BATCH_ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ENQUEUED_AT;
import static org.ulpgc.tarantino.common.mongo.MongoFields.GENERATION;
import static org.ulpgc.tarantino.common.mongo.MongoFields.HEARTBEAT_AT;
import static org.ulpgc.tarantino.common.mongo.MongoFields.LEASE_UNTIL;
import static org.ulpgc.tarantino.common.mongo.MongoFields.LOCATIONS;
import static org.ulpgc.tarantino.common.mongo.MongoFields.NODE;
import static org.ulpgc.tarantino.common.mongo.MongoFields.STATUS;
import static org.ulpgc.tarantino.common.mongo.MongoFields.TERM;

/** The indexes of SPEC §4.4, exactly those. {@code createIndexes} is idempotent, so every service can ensure them. */
public final class MongoIndexes {

    private MongoIndexes() {
    }

    /**
     * The indexes of {@code book_states} and {@code workers}, the two state collections the worker and {@code control}
     * both use: the workers of a node and the alive ones. {@code index_state} and {@code cluster_state} only need their
     * {@code _id}.
     */
    public static void ensureStateIndexes(MongoDatabase database) {
        database.getCollection(MongoCollections.BOOK_STATES).createIndexes(List.of(
                new IndexModel(Indexes.ascending(STATUS, ENQUEUED_AT)),
                new IndexModel(Indexes.ascending(STATUS, LEASE_UNTIL)),
                new IndexModel(Indexes.ascending(BATCH_ID)),
                new IndexModel(Indexes.ascending(GENERATION, STATUS)),
                new IndexModel(Indexes.ascending(LOCATIONS, STATUS))));
        database.getCollection(MongoCollections.WORKERS).createIndexes(List.of(
                new IndexModel(Indexes.ascending(NODE)),
                new IndexModel(Indexes.ascending(HEARTBEAT_AT))));
    }

    /** The index of {@code batches_g<generation>}, in both designs, before the first batch of that generation. */
    public static void ensureBatchIndexes(MongoDatabase database, int generation) {
        database.getCollection(MongoCollections.batches(generation)).createIndexes(List.of(
                new IndexModel(Indexes.ascending(STATUS, LEASE_UNTIL))));
    }

    /**
     * The indexes of {@code postings_g<generation>}, which only design {@code local} writes, before its first postings.
     * {@code metadata_g<n>} is only read by {@code _id} and needs none.
     */
    public static void ensurePostingsIndexes(MongoDatabase database, int generation) {
        database.getCollection(MongoCollections.postings(generation)).createIndexes(List.of(
                new IndexModel(Indexes.ascending(TERM, BATCH_ID), new IndexOptions().unique(true)),
                new IndexModel(Indexes.ascending(BATCH_ID))));
    }
}
