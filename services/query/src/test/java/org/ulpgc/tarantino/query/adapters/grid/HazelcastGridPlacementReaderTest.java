package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.grid.GridBookMetadata;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.MemberIdentity;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;
import org.ulpgc.tarantino.common.hazelcast.TwoMembers;
import org.ulpgc.tarantino.query.model.QueryPlacement.GridPublishedCounts;
import org.ulpgc.tarantino.query.model.QueryPlacement.TermPlacement;
import org.ulpgc.tarantino.query.model.Snapshot;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HazelcastGridPlacementReaderTest {

    private static final String BATCH_ONE = "6716f0c2a1b2c3d4e5f60701";
    private static final String BATCH_TWO = "6716f0c2a1b2c3d4e5f60702";
    private static final String WRITING_BATCH = "6716f0c2a1b2c3d4e5f60703";
    private static final String ABANDONED_BATCH = "6716f0c2a1b2c3d4e5f60704";

    @Test
    void sumsPublishedCountsAcrossTwoMembersExcludingUnpublishedDataAndResolvesTermOwner() throws IOException {
        try (TwoMembers members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"))) {
            HazelcastInstance first = members.first();
            HazelcastInstance second = members.second();

            IMap<PostingKey, PostingSegment> postings = first.getMap(GridContracts.postings(1));
            postings.put(new PostingKey("pride", BATCH_ONE), new PostingSegment(new int[] {10, 20}, new int[] {3, 5}));
            postings.put(new PostingKey("prejudice", BATCH_ONE), new PostingSegment(new int[] {10}, new int[] {2}));
            postings.put(new PostingKey("whale", BATCH_ONE), new PostingSegment(new int[] {20}, new int[] {7}));
            postings.put(new PostingKey("pride", BATCH_TWO), new PostingSegment(new int[] {30}, new int[] {4}));
            postings.put(new PostingKey("love", BATCH_TWO), new PostingSegment(new int[] {30, 40}, new int[] {1, 8}));
            postings.put(new PostingKey("pride", WRITING_BATCH), new PostingSegment(new int[] {900, 901}, new int[] {9, 9}));
            postings.put(new PostingKey("ghost", ABANDONED_BATCH), new PostingSegment(new int[] {902}, new int[] {1}));

            IMap<Integer, GridBookMetadata> metadata = first.getMap(GridContracts.metadata(1));
            for (int bookId : List.of(10, 20, 30, 40, 900, 902)) {
                metadata.put(bookId, new GridBookMetadata(
                        bookId, "Book " + bookId, "Author", List.of("author"),
                        List.of("en"), List.of("English"), 2000, 1900));
            }

            Map<Integer, BookFilter> filters = Map.of(
                    10, new BookFilter(List.of("author"), List.of("en"), 2000),
                    20, new BookFilter(List.of("author"), List.of("en"), 2000),
                    30, new BookFilter(List.of("author"), List.of("en"), 2000),
                    40, new BookFilter(List.of("author"), List.of("en"), 2000));
            Snapshot snapshot = Snapshot.empty(1).with(
                    Map.of(BATCH_ONE, List.of(10, 20), BATCH_TWO, List.of(30, 40)),
                    filters);

            HazelcastGridPlacementReader firstReader = new HazelcastGridPlacementReader(members::first, 2);
            HazelcastGridPlacementReader secondReader = new HazelcastGridPlacementReader(members::second, 2);

            GridPublishedCounts firstCounts = firstReader.publishedCounts(snapshot);
            GridPublishedCounts secondCounts = secondReader.publishedCounts(snapshot);

            assertEquals(5L, firstCounts.publishedEntriesOwned() + secondCounts.publishedEntriesOwned());
            assertEquals(7L, firstCounts.publishedPostingsOwned() + secondCounts.publishedPostingsOwned());
            assertEquals(4L, firstCounts.publishedMetadataOwned() + secondCounts.publishedMetadataOwned());

            assertEquals(GridPublishedCounts.ZERO, firstReader.publishedCounts(Snapshot.empty(2)));
            assertFalse(hasMap(first, GridContracts.postings(2)));
            assertFalse(hasMap(first, GridContracts.metadata(2)));

            Snapshot missingMapsSnapshot = Snapshot.empty(3).with(
                    Map.of(BATCH_ONE, List.of(10)),
                    Map.of(10, new BookFilter(List.of("author"), List.of("en"), 2000)));
            assertEquals(GridPublishedCounts.ZERO, firstReader.publishedCounts(missingMapsSnapshot));
            assertFalse(hasMap(first, GridContracts.postings(3)));
            assertFalse(hasMap(first, GridContracts.metadata(3)));

            TermPlacement loveFromFirst = firstReader.termPlacement("love").orElseThrow();
            TermPlacement loveFromSecond = secondReader.termPlacement("love").orElseThrow();
            int keyPartition = first.getPartitionService()
                    .getPartition(new PostingKey("love", BATCH_TWO))
                    .getPartitionId();
            String expectedOwner = MemberIdentity.of(
                    first.getPartitionService().getPartition("love").getOwner()).workerId();

            assertEquals("love", loveFromFirst.term());
            assertEquals(keyPartition, loveFromFirst.partition());
            assertEquals(expectedOwner, loveFromFirst.owner());
            assertTrue(Set.of("n1-w1", "n2-w1").contains(loveFromFirst.owner()));
            assertEquals(loveFromFirst, loveFromSecond);
            assertEquals(Optional.empty(), firstReader.termPlacement(null));
            assertEquals(Optional.empty(), firstReader.termPlacement(""));
            assertEquals(Optional.empty(), firstReader.termPlacement("   "));
            assertNull(firstReader.publishedCounts(null));
            assertEquals(first.getPartitionService().getPartition("love").getPartitionId(),
                    second.getPartitionService().getPartition("love").getPartitionId());
        }
    }

    @Test
    void handlesUnavailableMemberAndValidatesChunkSize() {
        HazelcastGridPlacementReader unavailable = new HazelcastGridPlacementReader(() -> {
            throw new IllegalStateException("member not ready");
        });
        Snapshot nonEmpty = Snapshot.empty(1).with(
                Map.of(BATCH_ONE, List.of(10)),
                Map.of(10, new BookFilter(List.of("author"), List.of("en"), 2000)));

        assertNull(unavailable.publishedCounts(null));
        assertEquals(GridPublishedCounts.ZERO, unavailable.publishedCounts(Snapshot.empty(1)));
        assertNull(unavailable.publishedCounts(nonEmpty));
        assertEquals(Optional.empty(), unavailable.termPlacement("love"));
        assertThrows(IllegalArgumentException.class, () -> new HazelcastGridPlacementReader(() -> null, 0));
    }

    private static boolean hasMap(HazelcastInstance member, String mapName) {
        return member.getDistributedObjects().stream()
                .anyMatch(object -> object instanceof IMap<?, ?> && mapName.equals(object.getName()));
    }
}
