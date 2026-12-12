package org.ulpgc.tarantino.control.adapters.mongo;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.model.WorkerRegistration;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;

import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RegistryNodeWorkersTest {

    private static final Duration REPAIR = Duration.ofSeconds(60);
    private static final Duration WORKER_TIMEOUT = Duration.ofSeconds(10);
    private static final long SECONDS_AGO_ALIVE_BUT_SILENT = 30;
    private static final long SECONDS_AGO_GONE = 120;

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @Test
    void aNodeIsGoneOnlyOnceNoneOfItsWorkersBeatWithinTheRepairTime() {
        register("n1", "n1-w1");
        register("n1", "n1-w2");
        register("n2", "n2-w1");
        register("n3", "n3-w1");
        beatAgo("n1-w2", SECONDS_AGO_GONE);
        beatAgo("n2-w1", SECONDS_AGO_ALIVE_BUT_SILENT);
        beatAgo("n3-w1", SECONDS_AGO_GONE);

        RegistryNodeWorkers workers = new RegistryNodeWorkers(new WorkerRegistry(database()), REPAIR, WORKER_TIMEOUT);

        assertEquals(List.of("n1", "n2"), workers.nodesNotGone());
        assertEquals(List.of("n1"), workers.aliveNodes());
        assertEquals(List.of("n1-w1"), workers.aliveWorkers().stream().map(WorkerAddress::workerId).toList());
    }

    private void register(String node, String workerId) {
        new WorkerRegistry(database()).register(new WorkerRegistration(new WorkerIdentity(workerId, node), node, 7000, "local",
                Map.of("http", 250), "3f2a9c1", List.of()));
    }

    private void beatAgo(String workerId, long seconds) {
        database().getCollection(MongoCollections.WORKERS).updateOne(Filters.eq(MongoFields.ID, workerId),
                Updates.set(MongoFields.HEARTBEAT_AT, new Date(System.currentTimeMillis() - Duration.ofSeconds(seconds).toMillis())));
    }

    private MongoDatabase database() {
        return MongoDatabases.database(mongo.uri());
    }
}
