package org.ulpgc.tarantino.control.adapters.mongo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Accumulators;
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.mongo.IndexState;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;
import org.ulpgc.tarantino.control.ports.StatusCounts;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.ulpgc.tarantino.common.mongo.MongoFields.HOLDER;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.LEASE_UNTIL;
import static org.ulpgc.tarantino.common.mongo.MongoFields.STATUS;

/**
 * The generation, the books per state, the leader and the alive workers that {@code GET /control/status} reports
 * (SPEC §6.5).
 */
public class MongoStatusCounts implements StatusCounts {

    private static final String COUNT = "count";

    private final IndexState indexState;
    private final MongoCollection<Document> states;
    private final MongoCollection<Document> clusterState;
    private final WorkerRegistry registry;
    private final Duration workerTimeout;

    public MongoStatusCounts(MongoDatabase database, Duration workerTimeout) {
        this.indexState = new IndexState(database);
        this.states = database.getCollection(MongoCollections.BOOK_STATES);
        this.clusterState = database.getCollection(MongoCollections.CLUSTER_STATE);
        this.registry = new WorkerRegistry(database);
        this.workerTimeout = workerTimeout;
    }

    /**
     * Throws {@code NoGenerationPointerException}, which the handlers answer with {@code 503}, until the startup creates
     * the pointer, because the port opens first (SPEC §2.4).
     */
    @Override
    public int currentGeneration() {
        return indexState.currentGeneration();
    }

    @Override
    public Optional<String> leader() {
        Bson liveLease = Filters.and(Filters.eq(ID, MongoCollections.CONTROL_LEADER), ServerTime.notPassed(LEASE_UNTIL));
        return Optional.ofNullable(clusterState.find(liveLease).first()).map(lease -> lease.getString(HOLDER));
    }

    @Override
    public int workersAlive() {
        return registry.alive(workerTimeout).size();
    }

    @Override
    public Map<BookStatus, Long> booksByStatus() {
        return states.aggregate(List.of(Aggregates.group("$" + STATUS, Accumulators.sum(COUNT, 1))))
                .into(new ArrayList<>()).stream()
                .collect(Collectors.toMap(group -> BookStatus.valueOf(group.getString(ID)),
                        group -> group.get(COUNT, Number.class).longValue()));
    }
}
