package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.operations.GridLog;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Two workers' members in the test JVM, {@code n1-w1} and {@code n2-w1}, configured as {@link HazelcastMembers} does, for
 * the grid tests of every module. Both run on this host, which is one {@code HOST_AWARE} group; Hazelcast then splits
 * that group in two, so each member backs up the other's partitions.
 */
public final class TwoMembers implements AutoCloseable {

    static final String LOOPBACK = "127.0.0.1";
    private static final String PARTITION_ASSIGNMENT = "partition-assignment";

    private final HazelcastInstance first;
    private final HazelcastInstance second;
    private final List<String> addresses;
    private final String cluster;
    private final Map<String, String> environment;
    private final Function<TarantinoConfig, GridLog> gridLogs;

    private TwoMembers(HazelcastInstance first, HazelcastInstance second, List<String> addresses, String cluster,
                       Map<String, String> environment, Function<TarantinoConfig, GridLog> gridLogs) {
        this.first = first;
        this.second = second;
        this.addresses = addresses;
        this.cluster = cluster;
        this.environment = environment;
        this.gridLogs = gridLogs;
    }

    public static TwoMembers start(Map<String, String> environment) throws IOException {
        return start(environment, worker -> new GridLog(worker.identity()));
    }

    /** Two members whose grid events go to the {@link GridLog} each one's configuration is given. */
    static TwoMembers start(Map<String, String> environment, Function<TarantinoConfig, GridLog> gridLogs) throws IOException {
        String cluster = "test-" + UUID.randomUUID();
        List<Integer> ports = List.of(freePort(), freePort());
        List<String> addresses = ports.stream().map(port -> LOOPBACK + ":" + port).toList();
        HazelcastInstance first = Hazelcast.newHazelcastInstance(config(environment, cluster, addresses, ports.get(0), "n1", gridLogs));
        HazelcastInstance second = Hazelcast.newHazelcastInstance(config(environment, cluster, addresses, ports.get(1), "n2", gridLogs));
        assignPartitions(first);
        return new TwoMembers(first, second, addresses, cluster, environment, gridLogs);
    }

    public HazelcastInstance first() {
        return first;
    }

    public HazelcastInstance second() {
        return second;
    }

    /** A third worker, {@code n3-w1}, that joins the two. */
    HazelcastInstance joinThird() throws IOException {
        return Hazelcast.newHazelcastInstance(config(environment, cluster, addresses, freePort(), "n3", gridLogs));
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
                                 Function<TarantinoConfig, GridLog> gridLogs) {
        Map<String, String> worker = new HashMap<>(environment);
        worker.putAll(Map.of("TARANTINO_NODE", node, "TARANTINO_ADVERTISE_HOST", LOOPBACK,
                "TARANTINO_HAZELCAST_PORT", String.valueOf(port), "TARANTINO_HAZELCAST", String.join(",", addresses),
                "TARANTINO_HAZELCAST_CLUSTER", cluster));
        TarantinoConfig tarantino = TarantinoConfig.from(worker, TarantinoService.WORKER);
        return HazelcastMembers.config(tarantino, gridLogs.apply(tarantino));
    }

    /** Hazelcast assigns partitions at the first operation that needs them, so owners are known from here on. */
    private static void assignPartitions(HazelcastInstance member) {
        member.getMap(PARTITION_ASSIGNMENT).size();
    }

    static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
