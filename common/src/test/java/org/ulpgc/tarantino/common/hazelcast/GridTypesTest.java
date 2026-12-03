package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.client.HazelcastClient;
import com.hazelcast.client.config.ClientConfig;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.grid.GridBookMetadata;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.GridPredicates;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GridTypesTest {

    private static final String FIRST_BATCH = "6716f0c2a1b2c3d4e5f60718";
    private static final String SECOND_BATCH = "6716f0c2a1b2c3d4e5f60719";
    private static final PostingSegment SEGMENT = new PostingSegment(new int[]{11, 84, 1342}, new int[]{3, 1, 17});
    private static final GridBookMetadata PRIDE = new GridBookMetadata(1342, "Pride and Prejudice", "Jane Austen",
            List.of("jane", "austen"), List.of("en"), List.of("English"), 1998, null);

    private static TwoMembers members;

    @BeforeAll
    static void startMembers() throws IOException {
        members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"));
    }

    @AfterAll
    static void stopMembers() {
        members.close();
    }

    @Test
    void carriesEachTypeToAnotherMemberAndToAClientThroughItsSerializer() {
        postings(members.first(), 1).put(new PostingKey("love", FIRST_BATCH), SEGMENT);
        metadata(members.first(), 1).put(1342, PRIDE);
        ClientConfig connectedAtStart = HazelcastClients.config(members.addresses(), members.cluster());
        connectedAtStart.getConnectionStrategyConfig().setAsyncStart(false);
        HazelcastInstance client = HazelcastClient.newHazelcastClient(connectedAtStart);
        try {
            for (HazelcastInstance reader : List.of(members.second(), client)) {
                assertEquals(SEGMENT, postings(reader, 1).get(new PostingKey("love", FIRST_BATCH)));
                assertEquals(PRIDE, metadata(reader, 1).get(1342));
            }
        } finally {
            client.shutdown();
        }
    }

    @Test
    void placesEveryBatchOfATermInThePartitionOfTheTerm() {
        var partitions = members.first().getPartitionService();
        int ofTerm = partitions.getPartition("love").getPartitionId();

        assertEquals(ofTerm, partitions.getPartition(new PostingKey("love", FIRST_BATCH)).getPartitionId());
        assertEquals(ofTerm, partitions.getPartition(new PostingKey("love", SECOND_BATCH)).getPartitionId());
    }

    @Test
    void removesTheEntriesOfOneBatchAndNothingElse() {
        IMap<PostingKey, PostingSegment> postings = postings(members.first(), 2);
        postings.putAll(Map.of(new PostingKey("love", FIRST_BATCH), SEGMENT, new PostingKey("peace", FIRST_BATCH), SEGMENT,
                new PostingKey("love", SECOND_BATCH), SEGMENT));

        postings.removeAll(GridPredicates.postingsOfBatch(FIRST_BATCH));

        assertEquals(Set.of(new PostingKey("love", SECOND_BATCH)), postings.keySet());
    }

    private static IMap<PostingKey, PostingSegment> postings(HazelcastInstance instance, int generation) {
        return instance.getMap(GridContracts.postings(generation));
    }

    private static IMap<Integer, GridBookMetadata> metadata(HazelcastInstance instance, int generation) {
        return instance.getMap(GridContracts.metadata(generation));
    }
}
