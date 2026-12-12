package org.ulpgc.tarantino.indexer.adapters.mongo;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.indexer.ports.IndexFootprint;

import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.IntFunction;

/**
 * {@code storageSize} plus {@code totalIndexSize}, from {@code $collStats}, of some collections of a generation
 * (SPEC §6.5). A collection that does not exist yet takes nothing.
 */
public class MongoFootprint implements IndexFootprint {

    private static final String STORAGE_STATS = "storageStats";
    private static final String STORAGE_SIZE = "storageSize";
    private static final String TOTAL_INDEX_SIZE = "totalIndexSize";

    private final MongoDatabase database;
    private final List<IntFunction<String>> collections;

    private MongoFootprint(MongoDatabase database, List<IntFunction<String>> collections) {
        this.database = database;
        this.collections = collections;
    }

    /** The whole index of design {@code local}: {@code metadata_g<n>}, {@code postings_g<n>} and {@code batches_g<n>}. */
    public static MongoFootprint ofLocalIndex(MongoDatabase database) {
        return new MongoFootprint(database, List.of(MongoCollections::metadata, MongoCollections::postings, MongoCollections::batches));
    }

    /** Only {@code batches_g<n>}, the part of design {@code grid}'s index that lives in MongoDB. */
    public static MongoFootprint ofBatches(MongoDatabase database) {
        return new MongoFootprint(database, List.of(MongoCollections::batches));
    }

    @Override
    public OptionalLong bytes(int generation) {
        Set<String> existing = database.listCollectionNames().into(new HashSet<>());
        return OptionalLong.of(collections.stream()
                .map(collection -> collection.apply(generation))
                .filter(existing::contains)
                .mapToLong(this::storageBytes)
                .sum());
    }

    private long storageBytes(String collection) {
        Document stats = database.getCollection(collection)
                .aggregate(List.of(new Document("$collStats", new Document(STORAGE_STATS, new Document()))))
                .first()
                .get(STORAGE_STATS, Document.class);
        return stats.get(STORAGE_SIZE, Number.class).longValue() + stats.get(TOTAL_INDEX_SIZE, Number.class).longValue();
    }
}
