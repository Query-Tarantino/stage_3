package org.ulpgc.tarantino.control.adapters.grid;

import com.hazelcast.config.Config;
import com.hazelcast.core.DistributedObject;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.grid.GridContracts;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HazelcastGenerationMapsTest {

    private HazelcastInstance member;

    @BeforeEach
    void startMember() {
        Config config = new Config().setClusterName("test-" + UUID.randomUUID()).setProperty("hazelcast.logging.type", "none");
        config.getNetworkConfig().getJoin().getMulticastConfig().setEnabled(false);
        member = Hazelcast.newHazelcastInstance(config);
    }

    @AfterEach
    void stopMember() {
        member.shutdown();
    }

    @Test
    void destroysBothMapsOfTheGenerationAndKeepsTheOthers() {
        IntStream.of(1, 2).forEach(this::fill);

        new HazelcastGenerationMaps(() -> member).destroy(1);

        assertEquals(List.of(GridContracts.metadata(2), GridContracts.postings(2)), mapNames());
        assertEquals(1, member.getMap(GridContracts.postings(2)).size());
    }

    @Test
    void destroyingAGenerationWithoutMapsLeavesTheGridEmpty() {
        new HazelcastGenerationMaps(() -> member).destroy(1);

        assertEquals(List.of(), mapNames());
    }

    private void fill(int generation) {
        member.getMap(GridContracts.metadata(generation)).put(1342, "metadata");
        member.getMap(GridContracts.postings(generation)).put("love", "postings");
    }

    private List<String> mapNames() {
        return member.getDistributedObjects().stream().map(DistributedObject::getName).sorted().toList();
    }
}
