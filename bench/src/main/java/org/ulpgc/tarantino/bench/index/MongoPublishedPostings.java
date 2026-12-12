package org.ulpgc.tarantino.bench.index;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Accumulators;
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.mongo.IndexState;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoFields;

import java.util.List;
import java.util.Optional;

/** {@link PublishedPostings} from the {@code batches_g<n>} of the current generation in MongoDB (SPEC §4.3). */
final class MongoPublishedPostings implements PublishedPostings {

    private static final String TOTAL = "total";

    private final MongoDatabase database;

    MongoPublishedPostings(MongoDatabase database) {
        this.database = database;
    }

    @Override
    public long count() {
        int generation = new IndexState(database).currentGeneration();
        Document sum = database.getCollection(MongoCollections.batches(generation)).aggregate(List.of(
                Aggregates.match(Filters.eq(MongoFields.STATUS, BatchStatus.PUBLISHED.name())),
                Aggregates.group(null, Accumulators.sum(TOTAL, "$" + MongoFields.POSTING_COUNT)))).first();
        return Optional.ofNullable(sum).map(total -> total.get(TOTAL, Number.class).longValue()).orElse(0L);
    }
}
