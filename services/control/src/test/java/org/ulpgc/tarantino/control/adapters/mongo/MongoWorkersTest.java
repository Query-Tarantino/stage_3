package org.ulpgc.tarantino.control.adapters.mongo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.model.Assignment;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.model.WorkerRegistration;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;
import org.ulpgc.tarantino.common.mongo.TwoAtOnce;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;
import org.ulpgc.tarantino.common.roles.RoleNames;
import org.ulpgc.tarantino.control.model.RegisteredWorker;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.nowPlus;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.set;

class MongoWorkersTest {

    private static final Duration WORKER_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration LONG_AGO = Duration.ofMinutes(-5);
    private static final List<String> CRAWLER_AND_QUERY = List.of(RoleNames.CRAWLER, RoleNames.QUERY);

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @Test
    void listsEveryWorkerByWorkerIdWithWhetherItIsAliveByTheServersClock() {
        register("n2-w1", "n2");
        register("n1-w1", "n1");
        workers().updateOne(Filters.eq(MongoFields.ID, "n2-w1"), set(new Document(MongoFields.HEARTBEAT_AT, nowPlus(LONG_AGO))));

        List<RegisteredWorker> listed = mongoWorkers().all();

        assertEquals(List.of("n1-w1", "n2-w1"), listed.stream().map(RegisteredWorker::workerId).toList());
        RegisteredWorker n1 = listed.getFirst();
        assertTrue(n1.alive());
        assertFalse(listed.getLast().alive());
        assertEquals(List.of("n1", "10.0.0.1", 7000), List.of(n1.node(), n1.host(), n1.port()));
        assertEquals(Map.of("http", 250, "index", 1), n1.threads());
        assertEquals(List.of(RoleNames.ALL, List.of(), 1), List.of(n1.rolesAssigned(), n1.rolesActive(), n1.assignment()));
    }

    @Test
    void assigningRolesWritesThemWithTheNextAssignmentNumber() {
        register("n1-w1", "n1");

        RegisteredWorker assigned = mongoWorkers().assign("n1-w1", CRAWLER_AND_QUERY).orElseThrow();

        assertEquals(CRAWLER_AND_QUERY, assigned.rolesAssigned());
        assertEquals(2, assigned.assignment());
        assertTrue(assigned.alive());
        assertEquals(Optional.of(new Assignment(CRAWLER_AND_QUERY, 2)), registry().beat("n1-w1", List.of()));
    }

    @Test
    void aWorkerMayBeAssignedNoRoleAtAll() {
        register("n1-w1", "n1");

        assertEquals(List.of(), mongoWorkers().assign("n1-w1", List.of()).orElseThrow().rolesAssigned());
    }

    @Test
    void aWorkerThatNeverRegisteredIsNeitherAssignedNorCreated() {
        assertEquals(Optional.empty(), mongoWorkers().assign("n9-w1", RoleNames.ALL));

        assertEquals(0, workers().countDocuments());
    }

    @Test
    void twoAssignmentsAtOnceAreBothCountedAndTheLaterOneStays() throws Exception {
        register("n1-w1", "n1");

        List<RegisteredWorker> outcomes = TwoAtOnce.call(() -> mongoWorkers().assign("n1-w1", CRAWLER_AND_QUERY).orElseThrow(),
                () -> mongoWorkers().assign("n1-w1", List.of(RoleNames.INDEXER)).orElseThrow());

        assertEquals(Set.of(2, 3), Set.of(outcomes.getFirst().assignment(), outcomes.getLast().assignment()));
        RegisteredWorker later = outcomes.getFirst().assignment() == 3 ? outcomes.getFirst() : outcomes.getLast();
        assertEquals(later.rolesAssigned(), mongoWorkers().all().getFirst().rolesAssigned());
    }

    private void register(String workerId, String node) {
        registry().register(new WorkerRegistration(new WorkerIdentity(workerId, node), "10.0.0." + node.substring(1), 7000, "local",
                Map.of("http", 250, "index", 1), "-", RoleNames.ALL));
    }

    private MongoWorkers mongoWorkers() {
        return new MongoWorkers(database(), WORKER_TIMEOUT);
    }

    private WorkerRegistry registry() {
        return new WorkerRegistry(database());
    }

    private MongoCollection<Document> workers() {
        return database().getCollection(MongoCollections.WORKERS);
    }

    private MongoDatabase database() {
        return MongoDatabases.database(mongo.uri());
    }
}
