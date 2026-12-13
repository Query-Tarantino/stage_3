package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import com.hazelcast.spi.exception.TargetDisconnectedException;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.grid.GridBookMetadata;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.GridPartitionLosses;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;
import org.ulpgc.tarantino.common.hazelcast.TwoMembers;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.common.terms.Tokenizer;
import org.ulpgc.tarantino.query.commands.SearchCommand;
import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.PostingsFetch;
import org.ulpgc.tarantino.query.model.SearchContext;
import org.ulpgc.tarantino.query.model.SearchOutcome;
import org.ulpgc.tarantino.query.model.SearchQuery;
import org.ulpgc.tarantino.query.model.Snapshot;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GridAdaptersTest {

    private static final String PUBLISHED_BATCH = "6716f0c2a1b2c3d4e5f60718";
    private static final String UNPUBLISHED_BATCH = "6716f0c2a1b2c3d4e5f60719";

    @Test
    void executesTermPostingsOnOwnersIgnoresNonSnapshotBatchesAndReadsMetadataAcrossTwoMembers() throws IOException {
        try (TwoMembers members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"))) {
            HazelcastInstance first = members.first();
            IMap<PostingKey, PostingSegment> postings = first.getMap(GridContracts.postings(1));
            postings.put(new PostingKey("pride", PUBLISHED_BATCH),
                    new PostingSegment(new int[] {84, 1342}, new int[] {3, 40}));
            postings.put(new PostingKey("prejudice", PUBLISHED_BATCH),
                    new PostingSegment(new int[] {1342}, new int[] {12}));
            postings.put(new PostingKey("pride", UNPUBLISHED_BATCH),
                    new PostingSegment(new int[] {9999}, new int[] {100}));

            IMap<Integer, GridBookMetadata> metadataMap = first.getMap(GridContracts.metadata(1));
            metadataMap.put(1342, new GridBookMetadata(
                    1342, "Pride and Prejudice", "Jane Austen", List.of("jane", "austen"),
                    List.of("en"), List.of("English"), 1998, 1813));
            metadataMap.put(84, new GridBookMetadata(
                    84, "Frankenstein", "Mary Shelley", List.of("mary", "shelley"),
                    List.of("en", "fr"), List.of("English", "French"), 1993, 1818));

            GridPostingsReader postingsReader = new GridPostingsReader(members::first, Duration.ofSeconds(5));
            GridMetadataReader metadataReader = new GridMetadataReader(members::first, Duration.ofSeconds(5));
            HazelcastGridHealth health = new HazelcastGridHealth(members::first, Duration.ofSeconds(5));

            PostingsFetch fetched = postingsReader.fetch(
                    1, List.of("pride", "prejudice"), List.of(PUBLISHED_BATCH), new SearchContext("req-1", true));
            assertEquals(2, fetched.postings().size());
            assertTrue(fetched.postings().stream()
                    .noneMatch(term -> term.bookIds().contains(9999)));
            assertFalse(fetched.computedBy().isEmpty());
            assertTrue(Set.of("n1-w1", "n2-w1").containsAll(fetched.computedBy()));

            Map<Integer, BookFilter> filters = metadataReader.filters(1, List.of(1342, 84));
            assertEquals(new BookFilter(List.of("jane", "austen"), List.of("en"), 1998), filters.get(1342));
            assertEquals(
                    Optional.of(new BookDetails(
                            1342, "Pride and Prejudice", "Jane Austen", "en", List.of("en"), 1998, 1813)),
                    metadataReader.bookDetails(1, 1342));

            Snapshot snapshot = Snapshot.empty(1).with(Map.of(PUBLISHED_BATCH, List.of(1342, 84)), filters);
            SearchCommand search = new SearchCommand(postingsReader, metadataReader, new Tokenizer(Set.of()));
            SearchOutcome outcome = search.execute(
                    snapshot,
                    new SearchQuery("pride prejudice", "Austen", List.of("austen"), "en", 1998, 0, 20),
                    new SearchContext("req-2", true),
                    "n1-w1");

            assertEquals(1, outcome.response().total());
            assertEquals(1342, outcome.response().results().getFirst().bookId());
            assertTrue(health.joined());
            assertTrue(health.clusterSafe());
            assertTrue(health.metadataComplete(1, Set.of(1342, 84)));
            assertFalse(health.metadataComplete(1, Set.of(1342, 84, 7777)));
        }
    }

    @Test
    void failsWithDependencyUnavailableWhenGridPostingsFailsOrTimesOut() {
        GridPostingsReader unavailable = new GridPostingsReader(
                () -> {
                    throw new TargetDisconnectedException("cluster down");
                },
                Duration.ofSeconds(1));

        ProblemException problem = assertThrows(
                ProblemException.class,
                () -> unavailable.fetch(1, List.of("pride"), List.of(PUBLISHED_BATCH), SearchContext.untraced("req-3")));
        assertEquals(ProblemCode.DEPENDENCY_UNAVAILABLE, problem.code());
    }

    @Test
    void singleFlightGuardPreventsRefreshTaskPileupAcrossConsecutiveTimeouts() throws IOException {
        try (TwoMembers members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"))) {
            IMap<Integer, GridBookMetadata> metadataMap = members.first().getMap(GridContracts.metadata(1));
            metadataMap.put(1342, new GridBookMetadata(
                    1342, "Pride and Prejudice", "Jane Austen", List.of("jane", "austen"),
                    List.of("en"), List.of("English"), 1998, 1813));

            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            AtomicInteger mapAccesses = new AtomicInteger();

            GridMetadataReader reader = new GridMetadataReader(
                    () -> {
                        if (mapAccesses.incrementAndGet() == 1) {
                            entered.countDown();
                            try {
                                release.await(5, TimeUnit.SECONDS);
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                            }
                        }
                        return members.first();
                    },
                    Duration.ofMillis(80));

            assertThrows(IllegalStateException.class, () -> reader.filters(1, List.of(1342)));
            assertTrue(entered.getCount() == 0);
            IllegalStateException skipped = assertThrows(
                    IllegalStateException.class, () -> reader.filters(1, List.of(1342)));
            assertTrue(skipped.getMessage().contains("still in flight"));
            assertEquals(1, mapAccesses.get());

            release.countDown();
            long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
            Map<Integer, BookFilter> recovered = null;
            while (System.nanoTime() < deadline) {
                try {
                    recovered = reader.filters(1, List.of(1342));
                    break;
                } catch (IllegalStateException stillFinishing) {
                    try {
                        Thread.sleep(20L);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            assertEquals(
                    Map.of(1342, new BookFilter(List.of("jane", "austen"), List.of("en"), 1998)),
                    recovered);
        }
    }

    @Test
    void failsWithDependencyUnavailableWhenPageMetadataIsIncompleteOrTimedOut() throws IOException {
        try (TwoMembers members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"))) {
            IMap<Integer, GridBookMetadata> metadataMap = members.first().getMap(GridContracts.metadata(1));
            metadataMap.put(1342, new GridBookMetadata(
                    1342, "Pride and Prejudice", "Jane Austen", List.of("jane", "austen"),
                    List.of("en"), List.of("English"), 1998, 1813));

            GridMetadataReader reader = new GridMetadataReader(members::first, Duration.ofSeconds(2));
            ProblemException incomplete = assertThrows(
                    ProblemException.class,
                    () -> reader.results(1, List.of(1342, 7777)));
            assertEquals(ProblemCode.DEPENDENCY_UNAVAILABLE, incomplete.code());

            CountDownLatch block = new CountDownLatch(1);
            GridMetadataReader slowReader = new GridMetadataReader(
                    () -> {
                        try {
                            block.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                        return members.first();
                    },
                    Duration.ofMillis(80));
            ProblemException timedOut = assertThrows(
                    ProblemException.class,
                    () -> slowReader.results(1, List.of(1342)));
            assertEquals(ProblemCode.DEPENDENCY_UNAVAILABLE, timedOut.code());
            block.countDown();
        }
    }

    @Test
    void deduplicatesAndDeterministicallyOrdersComputedByWorkersAcrossSameAndDifferentOwners() throws IOException {
        try (TwoMembers members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"))) {
            HazelcastInstance first = members.first();
            HazelcastInstance second = members.second();
            String firstId = first.getCluster().getLocalMember().getAttribute("worker_id");
            String secondId = second.getCluster().getLocalMember().getAttribute("worker_id");
            List<String> firstOwned = findTermsOwnedBy(first, first.getCluster().getLocalMember(), 2);
            List<String> secondOwned = findTermsOwnedBy(first, second.getCluster().getLocalMember(), 2);

            IMap<PostingKey, PostingSegment> postings = first.getMap(GridContracts.postings(1));
            for (String term : firstOwned) {
                postings.put(new PostingKey(term, PUBLISHED_BATCH),
                        new PostingSegment(new int[] {1342}, new int[] {5}));
            }
            for (String term : secondOwned) {
                postings.put(new PostingKey(term, PUBLISHED_BATCH),
                        new PostingSegment(new int[] {1342}, new int[] {3}));
            }

            GridPostingsReader reader = new GridPostingsReader(members::first, Duration.ofSeconds(5));

            PostingsFetch sameWorker = reader.fetch(
                    1, firstOwned, List.of(PUBLISHED_BATCH), new SearchContext("req-same", true));
            assertEquals(List.of(firstId), sameWorker.computedBy());

            List<String> expectedSorted = List.of(firstId, secondId).stream().sorted().toList();
            PostingsFetch multiWorker = reader.fetch(
                    1,
                    List.of(secondOwned.get(0), firstOwned.get(0), secondOwned.get(1), firstOwned.get(1)),
                    List.of(PUBLISHED_BATCH),
                    new SearchContext("req-multi", true));
            assertEquals(expectedSorted, multiWorker.computedBy());

            PostingsFetch noTasks = reader.fetch(
                    1, List.of(), List.of(PUBLISHED_BATCH), new SearchContext("req-empty", true));
            assertEquals(List.of(), noTasks.computedBy());
            assertEquals(List.of(), noTasks.postings());

            IMap<Integer, GridBookMetadata> metadataMap = first.getMap(GridContracts.metadata(1));
            metadataMap.put(1342, new GridBookMetadata(
                    1342, "Pride and Prejudice", "Jane Austen", List.of("jane", "austen"),
                    List.of("en"), List.of("English"), 1998, 1813));
            GridMetadataReader metadataReader = new GridMetadataReader(members::first, Duration.ofSeconds(5));
            HazelcastGridHealth health = new HazelcastGridHealth(members::first, Duration.ofSeconds(5));

            assertEquals(1, metadataReader.results(1, List.of(1342)).size());
            assertEquals(1, metadataReader.filters(1, List.of(1342)).size());
            assertTrue(metadataReader.hasActivePools());
            assertFalse(health.partitionLost(1));
            assertEquals(2, health.activeListenerCount());

            metadataReader.close();
            health.close();
            assertFalse(metadataReader.hasActivePools());
            assertEquals(0, health.activeListenerCount());

            assertEquals(1, metadataReader.results(1, List.of(1342)).size());
            assertFalse(health.partitionLost(1));
            assertEquals(2, health.activeListenerCount());
            metadataReader.close();
            health.close();
        }
    }

    @Test
    void aLossTheMemberRecordedIsStillSeenWhenTheRoleStartsAgain() throws IOException {
        try (TwoMembers members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"))) {
            HazelcastGridHealth firstStart = new HazelcastGridHealth(members::first, Duration.ofSeconds(5));
            GridPartitionLosses.of(members.first()).record(1);
            firstStart.close();

            HazelcastGridHealth secondStart = new HazelcastGridHealth(members::first, Duration.ofSeconds(5));

            assertTrue(secondStart.partitionLost(1));
            assertFalse(secondStart.partitionLost(2));
            secondStart.close();
        }
    }

    private static List<String> findTermsOwnedBy(
            HazelcastInstance instance, com.hazelcast.cluster.Member owner, int needed) {
        java.util.ArrayList<String> terms = new java.util.ArrayList<>(needed);
        for (int candidate = 0; candidate < 10_000 && terms.size() < needed; candidate++) {
            String term = "term" + candidate;
            if (owner.equals(instance.getPartitionService().getPartition(term).getOwner())) {
                terms.add(term);
            }
        }
        assertEquals(needed, terms.size());
        return terms;
    }
}
