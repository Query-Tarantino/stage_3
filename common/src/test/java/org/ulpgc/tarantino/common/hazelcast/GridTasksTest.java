package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.MemberIdentity;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;
import org.ulpgc.tarantino.common.grid.TermPostingsResult;
import org.ulpgc.tarantino.common.grid.TermPostingsTask;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class GridTasksTest {

    private static final int GENERATION = 1;
    private static final String TERM = "love";

    private static TwoMembers members;

    @BeforeAll
    static void startMembers() throws IOException {
        members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"));
        IMap<PostingKey, PostingSegment> postings = members.first().getMap(GridContracts.postings(GENERATION));
        postings.putAll(Map.of(
                new PostingKey(TERM, "a"), new PostingSegment(new int[]{11, 84}, new int[]{2, 5}),
                new PostingKey(TERM, "b"), new PostingSegment(new int[]{1342}, new int[]{17}),
                new PostingKey(TERM, "c"), new PostingSegment(new int[]{2600}, new int[]{9}),
                new PostingKey("peace", "a"), new PostingSegment(new int[]{2600}, new int[]{1})));
    }

    @AfterAll
    static void stopMembers() {
        members.close();
    }

    @Test
    void runsOnTheMemberThatOwnsTheTermWhicheverMemberSubmitsIt() {
        WorkerIdentity owner = MemberIdentity.of(members.first().getPartitionService().getPartition(TERM).getOwner());

        Set<WorkerIdentity> ranOn = List.of(members.first(), members.second()).stream()
                .map(submitter -> run(submitter, List.of("a")).ranOn())
                .collect(Collectors.toSet());

        assertEquals(Set.of(owner), ranOn);
    }

    @Test
    void returnsOnlyTheBatchesAskedForConcatenatedInTheirOrder() {
        TermPostingsResult result = run(members.second(), List.of("b", "a", "missing"));

        assertEquals(TERM, result.term());
        assertArrayEquals(new int[]{1342, 11, 84}, result.bookIds());
        assertArrayEquals(new int[]{17, 2, 5}, result.tfs());
    }

    private static TermPostingsResult run(HazelcastInstance submitter, List<String> batchIds) {
        try {
            return submitter.getExecutorService(GridContracts.EXECUTOR)
                    .submitToKeyOwner(new TermPostingsTask(GENERATION, TERM, batchIds, "5f1c9e0a7b3d4c21", true), TERM)
                    .get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
