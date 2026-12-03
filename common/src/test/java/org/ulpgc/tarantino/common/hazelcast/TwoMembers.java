package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Two workers' members in the test JVM, {@code n1-w1} and {@code n2-w1}, configured as {@link HazelcastMembers} does. Both
 * run on this host, so {@code HOST_AWARE} gives them no backups; {@link #onTwoHosts} lifts it for tests that need them.
 */
final class TwoMembers implements AutoCloseable {

    static final String LOOPBACK = "127.0.0.1";
    private static final String PARTITION_ASSIGNMENT = "partition-assignment";

    private final HazelcastInstance first;
    private final HazelcastInstance second;
    private final List<String> addresses;
    private final String cluster;

    private TwoMembers(HazelcastInstance first, HazelcastInstance second, List<String> addresses, String cluster) {
        this.first = first;
        this.second = second;
        this.addresses = addresses;
        this.cluster = cluster;
    }

    static TwoMembers start(Map<String, String> environment) throws IOException {
        return start(environment, false);
    }

    /** Two members whose partitions are backed up on each other, as two workers on two nodes would be. */
    static TwoMembers onTwoHosts(Map<String, String> environment) throws IOException {
        return start(environment, true);
    }

    private static TwoMembers start(Map<String, String> environment, boolean twoHosts) throws IOException {
        String cluster = "test-" + UUID.randomUUID();
        List<Integer> ports = List.of(freePort(), freePort());
        List<String> addresses = ports.stream().map(port -> LOOPBACK + ":" + port).toList();
        HazelcastInstance first = Hazelcast.newHazelcastInstance(config(environment, cluster, addresses, ports.get(0), "n1", twoHosts));
        HazelcastInstance second = Hazelcast.newHazelcastInstance(config(environment, cluster, addresses, ports.get(1), "n2", twoHosts));
        assignPartitions(first);
        return new TwoMembers(first, second, addresses, cluster);
    }

    HazelcastInstance first() {
        return first;
    }

    HazelcastInstance second() {
        return second;
    }

    List<String> addresses() {
        return addresses;
    }

    String cluster() {
        return cluster;
    }

    @Override
    public void close() {
        Hazelcast.shutdownAll();
    }

    private static Config config(Map<String, String> environment, String cluster, List<String> addresses, int port, String node,
                                 boolean twoHosts) {
        Map<String, String> worker = new HashMap<>(environment);
        worker.putAll(Map.of("TARANTINO_NODE", node, "TARANTINO_ADVERTISE_HOST", LOOPBACK,
                "TARANTINO_HAZELCAST_PORT", String.valueOf(port), "TARANTINO_HAZELCAST", String.join(",", addresses),
                "TARANTINO_HAZELCAST_CLUSTER", cluster));
        Config config = HazelcastMembers.config(TarantinoConfig.from(worker, TarantinoService.WORKER));
        config.getPartitionGroupConfig().setEnabled(!twoHosts);
        return config;
    }

    /** Hazelcast assigns partitions at the first operation that needs them, so owners are known from here on. */
    private static void assignPartitions(HazelcastInstance member) {
        member.getMap(PARTITION_ASSIGNMENT).size();
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
