package org.ulpgc.tarantino.query.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.BatchPublished;
import org.ulpgc.tarantino.common.model.IndexVersion;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.SnapshotLog;
import org.ulpgc.tarantino.query.model.SearchResult;
import org.ulpgc.tarantino.query.model.Snapshot;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.ports.GridHealth;
import org.ulpgc.tarantino.query.ports.MetadataReader;
import org.ulpgc.tarantino.query.ports.PublishedBatches;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnapshotRefresherTest {

    private static final MetadataReader NO_METADATA = (generation, bookIds) -> List.of();
    private static final Duration A_MINUTE = Duration.ofMinutes(1);

    private final FakeBatches batches = new FakeBatches();
    private static final SnapshotLog SNAPSHOT_LOG = new SnapshotLog(new WorkerIdentity("n1-w1", "n1"));

    private final SnapshotRefresher refresher = withoutGrid(batches, NO_METADATA, SNAPSHOT_LOG);

    @Test
    void hasNoSnapshotUntilItsFirstRefresh() {
        assertEquals(Optional.empty(), refresher.current());

        refresher.refresh();

        assertEquals(Optional.of(Snapshot.empty(1)), refresher.current());
    }

    @Test
    void loadsOnlyTheBatchesItDidNotHaveComparedById() {
        batches.publish(1, "a", List.of(1342, 84));
        refresher.refresh();
        batches.publish(1, "b", List.of(11));
        batches.requested.clear();

        refresher.refresh();

        assertEquals(snapshot(1, Map.of("a", List.of(1342, 84), "b", List.of(11))), refresher.current().orElseThrow());
        assertEquals(List.of(List.of("b")), batches.requested);
    }

    @Test
    void readsFilterMetadataForNewlyPublishedBatches() {
        MetadataReader metadata = new MetadataReader() {
            @Override
            public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
                return List.of();
            }

            @Override
            public Map<Integer, BookFilter> filters(int generation, Collection<Integer> bookIds) {
                return Map.of(
                        1342, new BookFilter(List.of("en"), 1998),
                        84, new BookFilter(List.of("en", "de"), 1818));
            }
        };
        SnapshotRefresher customRefresher = withoutGrid(batches, metadata, SNAPSHOT_LOG);
        batches.publish(1, "a", List.of(1342, 84));

        customRefresher.refresh();

        Snapshot snapshot = customRefresher.current().orElseThrow();
        assertEquals(2, snapshot.bookCount());
        assertEquals(2, snapshot.filtersSummary().totalBooks());
        assertEquals(1818, snapshot.filtersSummary().years().min());
        assertEquals(1998, snapshot.filtersSummary().years().max());
        assertEquals(2, snapshot.filtersSummary().languages().getFirst().books());
        assertEquals("en", snapshot.filtersSummary().languages().getFirst().code());
    }

    @Test
    void swapsTheWholeSnapshotWhenTheGenerationChanges() {
        batches.publish(1, "a", List.of(1342, 84));
        refresher.refresh();
        batches.publish(2, "c", List.of(1342));
        batches.generation = 2;

        refresher.refresh();

        assertEquals(snapshot(2, Map.of("c", List.of(1342))), refresher.current().orElseThrow());
    }

    @Test
    void logsEachBatchOnceWhenItEntersTheSnapshotAndAllOfANewGeneration() {
        List<String> logged = new ArrayList<>();
        SnapshotRefresher logging = withoutGrid(batches, NO_METADATA, new SnapshotLog(new WorkerIdentity("n1-w1", "n1")) {
            @Override
            public void write(String batchId, int generation, String indexVersion, long loadMillis) {
                logged.add(batchId + "@" + indexVersion);
            }
        });
        batches.publish(1, "a", List.of(1342));
        logging.refresh();
        logging.refresh();
        batches.publish(2, "b", List.of(84));
        batches.publish(2, "c", List.of(11));
        batches.generation = 2;

        logging.refresh();

        String secondGeneration = IndexVersion.of(2, List.of("b", "c"));
        assertEquals(List.of("a@" + IndexVersion.of(1, List.of("a")), "b@" + secondGeneration, "c@" + secondGeneration), logged);
    }

    @Test
    void keepsThePreviousSnapshotWhenMongoFails() {
        batches.publish(1, "a", List.of(1342));
        refresher.refresh();
        batches.failing = true;

        refresher.refreshOrKeep();

        assertEquals(snapshot(1, Map.of("a", List.of(1342))), refresher.current().orElseThrow());
    }

    @Test
    void aNoticedBatchCountsAsLagUntilARefreshLoadsIt() {
        batches.publish(1, "a", List.of(1342));
        refresher.refresh();
        refresher.noticePublished(new BatchPublished("b", 1, 1, Instant.now().minus(A_MINUTE)));
        assertTrue(refresher.lagSeconds() >= A_MINUTE.toSeconds() - 1);

        batches.publish(1, "b", List.of(84));
        refresher.refresh();

        assertEquals(0, refresher.lagSeconds());
    }

    @Test
    void aLateNoticeOfABatchAlreadyLoadedAddsNoLag() {
        batches.publish(1, "a", List.of(1342));
        refresher.refresh();

        refresher.noticePublished(new BatchPublished("a", 1, 1, Instant.now().minus(A_MINUTE)));

        assertEquals(0, refresher.lagSeconds());
    }

    @Test
    void picksUpBatchesWhenNotificationIsLostOrPublishedOutOfOrder() {
        batches.publish(1, "batch-2", List.of(84));
        refresher.refresh();
        assertEquals(Set.of("batch-2"), refresher.current().orElseThrow().batchIds());

        batches.publish(1, "batch-1", List.of(1342));
        batches.publish(1, "batch-3", List.of(11));
        batches.requested.clear();

        refresher.refresh();

        Snapshot snapshot = refresher.current().orElseThrow();
        assertEquals(Set.of("batch-1", "batch-2", "batch-3"), snapshot.batchIds());
        assertEquals(Set.of(84, 1342, 11), snapshot.bookIds());
        assertEquals(1, batches.requested.size());
        assertEquals(Set.of("batch-1", "batch-3"), Set.copyOf(batches.requested.getFirst()));
    }

    @Test
    void marksGenerationDegradedOnlyOnceUnderConcurrentDetection() throws Exception {
        AtomicInteger markCalls = new AtomicInteger();
        FakeBatches concurrentBatches = new FakeBatches() {
            @Override
            public boolean markDegraded(int degradedGeneration) {
                markCalls.incrementAndGet();
                return super.markDegraded(degradedGeneration);
            }
        };
        concurrentBatches.publish(1, "a", List.of(1342));
        Set<Integer> lostGenerations = Set.of(1);
        GridHealth health = gridHealth(lostGenerations);
        SnapshotRefresher gridRefresher = new SnapshotRefresher(
                concurrentBatches, filtersMetadata(1342), null, health, SNAPSHOT_LOG, Clock.systemUTC());

        CyclicBarrier barrier = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> first = pool.submit(() -> {
                awaitBarrier(barrier);
                gridRefresher.markDegradedSafely(1, false);
            });
            Future<?> second = pool.submit(() -> {
                awaitBarrier(barrier);
                gridRefresher.markDegradedSafely(1, false);
            });
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        }

        assertEquals(1, markCalls.get());
        assertTrue(gridRefresher.isGridDegraded());
    }

    @Test
    void staleGenerationCannotOverwriteNewerSnapshotOrReDegradeAfterRebuild() throws Exception {
        FakeBatches switchingBatches = new FakeBatches();
        switchingBatches.publish(1, "g1-batch", List.of(1342));
        switchingBatches.publish(2, "g2-batch", List.of(84));

        CountDownLatch gen1EnteredFilters = new CountDownLatch(1);
        CountDownLatch releaseGen1 = new CountDownLatch(1);
        MetadataReader gatedMetadata = new MetadataReader() {
            @Override
            public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
                return List.of();
            }

            @Override
            public Map<Integer, BookFilter> filters(int generation, Collection<Integer> bookIds) {
                if (generation == 1) {
                    gen1EnteredFilters.countDown();
                    awaitLatch(releaseGen1);
                    return Map.of();
                }
                return Map.of(84, new BookFilter(List.of("shelley"), List.of("en"), 1818));
            }
        };
        GridHealth health = gridHealth(Set.of());
        SnapshotRefresher gridRefresher = new SnapshotRefresher(
                switchingBatches, gatedMetadata, null, health, SNAPSHOT_LOG, Clock.systemUTC());

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> staleRefresh = pool.submit(gridRefresher::refresh);
            assertTrue(gen1EnteredFilters.await(5, TimeUnit.SECONDS));

            switchingBatches.generation = 2;
            switchingBatches.degraded = false;
            gridRefresher.refresh();
            assertEquals(2, gridRefresher.current().orElseThrow().generation());
            assertFalse(gridRefresher.isGridDegraded());

            releaseGen1.countDown();
            staleRefresh.get(5, TimeUnit.SECONDS);
        }

        assertEquals(2, gridRefresher.current().orElseThrow().generation());
        assertFalse(gridRefresher.isGridDegraded());
        assertEquals(List.of(), switchingBatches.markedDegraded);
    }

    @Test
    void rebuildClearsDegradedStateEvenWhenPreviousGenerationStillReportsPartitionLost() {
        FakeBatches rebuildingBatches = new FakeBatches();
        rebuildingBatches.publish(1, "g1-batch", List.of(1342));
        rebuildingBatches.publish(2, "g2-batch", List.of(1342));
        GridHealth gen1LostOnly = gridHealth(Set.of(1));
        SnapshotRefresher gridRefresher = new SnapshotRefresher(
                rebuildingBatches, filtersMetadata(1342), null, gen1LostOnly, SNAPSHOT_LOG, Clock.systemUTC());

        gridRefresher.refresh();
        assertTrue(gridRefresher.isGridDegraded());
        assertEquals(List.of(1), rebuildingBatches.markedDegraded);

        rebuildingBatches.generation = 2;
        rebuildingBatches.degraded = false;
        gridRefresher.refresh();

        assertEquals(2, gridRefresher.current().orElseThrow().generation());
        assertFalse(gridRefresher.isGridDegraded());
        gridRefresher.markDegradedSafely(1, false);
        assertFalse(gridRefresher.isGridDegraded());
        assertEquals(List.of(1), rebuildingBatches.markedDegraded);
    }

    private static MetadataReader filtersMetadata(int bookId) {
        return new MetadataReader() {
            @Override
            public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
                return List.of();
            }

            @Override
            public Map<Integer, BookFilter> filters(int generation, Collection<Integer> bookIds) {
                return Map.of(bookId, new BookFilter(List.of("austen"), List.of("en"), 1998));
            }
        };
    }

    private static GridHealth gridHealth(Set<Integer> lostGenerations) {
        return new GridHealth() {
            @Override
            public boolean enabled() {
                return true;
            }

            @Override
            public boolean joined() {
                return true;
            }

            @Override
            public boolean clusterSafe() {
                return true;
            }

            @Override
            public boolean partitionLost(int generation) {
                return lostGenerations.contains(generation);
            }

            @Override
            public boolean metadataComplete(int generation, Set<Integer> publishedBookIds) {
                return true;
            }
        };
    }

    private static SnapshotRefresher withoutGrid(PublishedBatches publishedBatches, MetadataReader metadata, SnapshotLog log) {
        return new SnapshotRefresher(publishedBatches, metadata, null, GridHealth.NONE, log, Clock.systemUTC());
    }

    private static void awaitBarrier(CyclicBarrier barrier) {
        try {
            barrier.await(5, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new AssertionError("Barrier synchronization failed", failure);
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted waiting for latch", interrupted);
        }
    }

    private static Snapshot snapshot(int generation, Map<String, List<Integer>> booksByBatch) {
        return Snapshot.empty(generation).with(booksByBatch, Map.of());
    }

    private static class FakeBatches implements PublishedBatches {

        private final Map<Integer, Map<String, List<Integer>>> published = new HashMap<>();
        private final List<List<String>> requested = new CopyOnWriteArrayList<>();
        private final List<Integer> markedDegraded = new CopyOnWriteArrayList<>();
        private volatile int generation = 1;
        private volatile boolean degraded;
        private volatile boolean failing;

        void publish(int batchGeneration, String batchId, List<Integer> bookIds) {
            published.computeIfAbsent(batchGeneration, key -> new LinkedHashMap<>()).put(batchId, bookIds);
        }

        @Override
        public int currentGeneration() {
            if (failing) {
                throw new IllegalStateException("Mongo does not answer");
            }
            return generation;
        }

        @Override
        public CurrentIndexState currentState() {
            return new CurrentIndexState(currentGeneration(), degraded);
        }

        @Override
        public boolean markDegraded(int degradedGeneration) {
            degraded = true;
            markedDegraded.add(degradedGeneration);
            return true;
        }

        @Override
        public List<String> publishedBatchIds(int batchGeneration) {
            return List.copyOf(published.getOrDefault(batchGeneration, Map.of()).keySet());
        }

        @Override
        public Map<String, List<Integer>> bookIds(int batchGeneration, Collection<String> batchIds) {
            requested.add(List.copyOf(batchIds));
            Map<String, List<Integer>> books = new HashMap<>();
            batchIds.forEach(batchId -> books.put(batchId, published.get(batchGeneration).get(batchId)));
            return books;
        }
    }
}
