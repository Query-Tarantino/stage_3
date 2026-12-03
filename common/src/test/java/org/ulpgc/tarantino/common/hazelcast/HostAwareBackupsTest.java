package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.SocketException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class HostAwareBackupsTest {

    private static final int ENTRIES = 1_000;
    private static final PostingSegment SEGMENT = new PostingSegment(new int[]{1342}, new int[]{1});

    @AfterEach
    void shutDown() {
        Hazelcast.shutdownAll();
    }

    @Test
    void keepsEveryEntryWhenBothWorkersOfOneNodeStopAtOnce() throws Exception {
        Optional<String> otherHost = nonLoopbackAddress();
        assumeTrue(otherHost.isPresent(), "this machine has no address besides the loopback");
        List<Integer> ports = List.of(freePort(), freePort(), freePort());
        List<String> hosts = List.of(TwoMembers.LOOPBACK, TwoMembers.LOOPBACK, otherHost.get());
        List<String> addresses = IntStream.range(0, ports.size()).mapToObj(i -> hosts.get(i) + ":" + ports.get(i)).toList();
        String cluster = "test-" + UUID.randomUUID();
        HazelcastInstance n1w1 = member(cluster, addresses, hosts.get(0), ports.get(0), "n1", "n1-w1");
        HazelcastInstance n1w2 = member(cluster, addresses, hosts.get(1), ports.get(1), "n1", "n1-w2");
        HazelcastInstance n2w1 = member(cluster, addresses, hosts.get(2), ports.get(2), "n2", "n2-w1");
        IMap<PostingKey, PostingSegment> postings = n1w1.getMap(GridContracts.postings(1));
        postings.putAll(IntStream.range(0, ENTRIES).boxed()
                .collect(Collectors.toMap(term -> new PostingKey("term" + term, "batch"), term -> SEGMENT)));

        CompletableFuture.allOf(CompletableFuture.runAsync(() -> n1w1.getLifecycleService().terminate()),
                CompletableFuture.runAsync(() -> n1w2.getLifecycleService().terminate())).join();

        assertEquals(ENTRIES, n2w1.getMap(GridContracts.postings(1)).size());
    }

    private static HazelcastInstance member(String cluster, List<String> addresses, String host, int port, String node,
                                            String workerId) {
        TarantinoConfig worker = TarantinoConfig.from(Map.of("TARANTINO_INDEX_DESIGN", "grid", "TARANTINO_NODE", node,
                "TARANTINO_WORKER_ID", workerId, "TARANTINO_ADVERTISE_HOST", host, "TARANTINO_HAZELCAST_PORT", String.valueOf(port),
                "TARANTINO_HAZELCAST", String.join(",", addresses), "TARANTINO_HAZELCAST_CLUSTER", cluster), TarantinoService.WORKER);
        return Hazelcast.newHazelcastInstance(HazelcastMembers.config(worker));
    }

    private static Optional<String> nonLoopbackAddress() throws SocketException {
        return NetworkInterface.networkInterfaces()
                .filter(HostAwareBackupsTest::isUp)
                .flatMap(NetworkInterface::inetAddresses)
                .filter(address -> address instanceof Inet4Address && !address.isLoopbackAddress() && !address.isLinkLocalAddress())
                .map(InetAddress::getHostAddress)
                .findFirst();
    }

    private static boolean isUp(NetworkInterface networkInterface) {
        try {
            return networkInterface.isUp() && !networkInterface.isLoopback();
        } catch (SocketException e) {
            return false;
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
