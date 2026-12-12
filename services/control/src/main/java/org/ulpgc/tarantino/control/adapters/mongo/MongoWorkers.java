package org.ulpgc.tarantino.control.adapters.mongo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Sorts;
import org.bson.Document;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.control.model.RegisteredWorker;
import org.ulpgc.tarantino.control.ports.Workers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.ulpgc.tarantino.common.mongo.MongoFields.ASSIGNED_AT;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ASSIGNMENT;
import static org.ulpgc.tarantino.common.mongo.MongoFields.HEARTBEAT_AT;
import static org.ulpgc.tarantino.common.mongo.MongoFields.HOST;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.NODE;
import static org.ulpgc.tarantino.common.mongo.MongoFields.PORT;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ROLES_ACTIVE;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ROLES_ASSIGNED;
import static org.ulpgc.tarantino.common.mongo.MongoFields.STARTED_AT;
import static org.ulpgc.tarantino.common.mongo.MongoFields.THREADS;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.NOW;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.literal;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.set;

/**
 * The documents of {@code workers}, each with {@code alive} worked out by the server's clock: its {@code heartbeat_at}
 * newer than {@code $$NOW} minus {@code TARANTINO_WORKER_TIMEOUT_SECONDS} (SPEC §4.3), and “Assign roles” (SPEC §5.1).
 */
public class MongoWorkers implements Workers {

    private static final String ALIVE = "alive";
    private static final int INCLUDED = 1;
    private static final int ONE_MORE_ASSIGNMENT = 1;

    private final MongoCollection<Document> workers;
    private final Duration workerTimeout;

    public MongoWorkers(MongoDatabase database, Duration workerTimeout) {
        this.workers = database.getCollection(MongoCollections.WORKERS);
        this.workerTimeout = workerTimeout;
    }

    @Override
    public List<RegisteredWorker> all() {
        return workers.aggregate(List.of(Aggregates.project(listed()), Aggregates.sort(Sorts.ascending(ID))))
                .map(MongoWorkers::registeredWorker)
                .into(new ArrayList<>());
    }

    @Override
    public Optional<RegisteredWorker> assign(String workerId, List<String> roles) {
        Document change = new Document(ROLES_ASSIGNED, literal(roles))
                .append(ASSIGNMENT, new Document("$add", List.of("$" + ASSIGNMENT, ONE_MORE_ASSIGNMENT)))
                .append(ASSIGNED_AT, NOW);
        FindOneAndUpdateOptions listedAfter = new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER).projection(listed());
        return Optional.ofNullable(workers.findOneAndUpdate(Filters.eq(ID, workerId), set(change), listedAfter))
                .map(MongoWorkers::registeredWorker);
    }

    private Document listed() {
        Document fields = new Document();
        List.of(NODE, HOST, PORT, THREADS, ROLES_ASSIGNED, ROLES_ACTIVE, ASSIGNMENT, STARTED_AT, HEARTBEAT_AT)
                .forEach(field -> fields.append(field, INCLUDED));
        return fields.append(ALIVE, ServerTime.newerThan(HEARTBEAT_AT, workerTimeout));
    }

    private static Map<String, Integer> threads(Document worker) {
        Document threads = Optional.ofNullable(worker.get(THREADS, Document.class)).orElseGet(Document::new);
        return threads.keySet().stream().collect(Collectors.toMap(Function.identity(), threads::getInteger,
                (first, second) -> first, LinkedHashMap::new));
    }

    private static RegisteredWorker registeredWorker(Document worker) {
        return new RegisteredWorker(worker.getString(ID), worker.getString(NODE), worker.getString(HOST), worker.getInteger(PORT),
                threads(worker), worker.getBoolean(ALIVE), worker.getList(ROLES_ASSIGNED, String.class), worker.getList(ROLES_ACTIVE, String.class),
                worker.getInteger(ASSIGNMENT), worker.getDate(STARTED_AT).toInstant(), worker.getDate(HEARTBEAT_AT).toInstant());
    }
}
