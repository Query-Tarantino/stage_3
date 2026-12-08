package org.ulpgc.tarantino.common.startup;

import com.hazelcast.core.HazelcastInstance;
import com.mongodb.client.MongoDatabase;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.hazelcast.HazelcastBroker;
import org.ulpgc.tarantino.common.hazelcast.HazelcastClients;
import org.ulpgc.tarantino.common.hazelcast.HazelcastConnection;
import org.ulpgc.tarantino.common.http.Dependency;
import org.ulpgc.tarantino.common.http.Health;
import org.ulpgc.tarantino.common.messaging.Broker;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;

import java.util.List;
import java.util.function.Supplier;

/**
 * The Mongo database and the Hazelcast queues of a service, opened without waiting for either to answer.
 * {@code hazelcast} gives, on each use, the member or client behind {@code broker}, for the maps and the executor of
 * design {@code grid} (SPEC §4.2); it throws while there is none yet.
 */
public record Connections(String mongoUri, MongoDatabase database, Broker broker, Supplier<HazelcastInstance> hazelcast) {

    public static Connections open(TarantinoConfig config) {
        HazelcastConnection client = HazelcastClients.connect(config.hazelcastMembers(), config.hazelcastCluster());
        return new Connections(config.mongoUri(), MongoDatabases.database(config.mongoUri()), HazelcastBroker.of(client), client::client);
    }

    /** Mongo and Hazelcast, in the order {@code /health} lists them in {@code down}. */
    public List<Dependency> dependencies() {
        return List.of(new Dependency(Health.MONGO, () -> MongoDatabases.answers(mongoUri)),
                new Dependency(broker.name(), broker::connected));
    }
}
