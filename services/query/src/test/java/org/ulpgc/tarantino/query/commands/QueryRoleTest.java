package org.ulpgc.tarantino.query.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.model.BatchPublished;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.SnapshotLog;
import org.ulpgc.tarantino.common.roles.RoleState;
import org.ulpgc.tarantino.common.terms.Tokenizer;
import org.ulpgc.tarantino.query.model.BatchSegment;
import org.ulpgc.tarantino.query.model.BatchSegment.CompactPostings;
import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.QueryNotReadyException;
import org.ulpgc.tarantino.query.model.ReadinessStatus;
import org.ulpgc.tarantino.query.model.SearchResult;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.ports.BatchLoader;
import org.ulpgc.tarantino.query.ports.GridHealth;
import org.ulpgc.tarantino.query.ports.MetadataReader;
import org.ulpgc.tarantino.query.ports.PublishedBatches;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueryRoleTest {

    private static final WorkerIdentity WORKER = new WorkerIdentity("n1-w1", "n1");
    private static final MetadataReader NO_METADATA = (generation, bookIds) -> List.of();
    private static final SnapshotLog SNAPSHOT_LOG = new SnapshotLog(WORKER);

    @Test
    void startsLoadsBecomesActiveStopsAndRestartsCleanlyTwice() throws InterruptedException {
        FakeBatches batches = new FakeBatches();
        batches.publish(1, "batch-1", List.of(1342));
        BatchLoader loader = (generation, batchId, bookIds) -> new BatchSegment(
                Map.of("pride", new CompactPostings(new int[] {1342}, new int[] {5})),
                Map.of(1342, new BookDetails(
                        1342, "Pride and Prejudice", "Jane Austen", "en", List.of("en"), 1998, 1813)),
                Map.of(1342, new BookFilter(List.of("jane", "austen"), List.of("en"), 1998)));
        SnapshotRefresher refresher = new SnapshotRefresher(
                batches, loader, SNAPSHOT_LOG, Clock.systemUTC());
        SearchCommand search = new SearchCommand((g, t, b) -> List.of(), NO_METADATA, new Tokenizer(Set.of()));
        AtomicInteger subscriptions = new AtomicInteger();
        QueryRole role = new QueryRole(
                WORKER, IndexDesign.LOCAL, Duration.ofMillis(40), Duration.ofSeconds(10),
                refresher, search, NO_METADATA, listener -> subscriptions.incrementAndGet(), UnaryOperator.identity());

        assertEquals(RoleState.STOPPED, role.state());
        ReadinessStatus beforeStart = role.readiness();
        assertFalse(beforeStart.ready());
        assertTrue(beforeStart.reasons().contains(ReadinessStatus.ROLE_NOT_ACTIVE));
        assertTrue(beforeStart.reasons().contains(ReadinessStatus.LOADING));
        assertThrows(QueryNotReadyException.class, role::requireServeableSnapshot);

        role.start();
        await(() -> role.state() == RoleState.ACTIVE);
        assertTrue(role.readiness().ready());
        assertEquals(1, role.readiness().books());
        assertEquals(1, refresher.localCopy().orElseThrow().generation());

        role.stop();
        await(() -> role.state() == RoleState.STOPPED);
        assertTrue(refresher.current().isEmpty());
        assertTrue(refresher.localCopy().isEmpty());
        assertFalse(role.readiness().ready());

        role.start();
        await(() -> role.state() == RoleState.ACTIVE);
        assertTrue(role.readiness().ready());
        assertEquals(1, subscriptions.get());

        role.stop();
        await(() -> role.state() == RoleState.STOPPED);
        assertTrue(refresher.current().isEmpty());
    }

    @Test
    void retriesWhenTheInitialSubscriptionFails() throws InterruptedException {
        FakeBatches batches = new FakeBatches();
        SnapshotRefresher refresher = new SnapshotRefresher(batches, NO_METADATA, GridHealth.NONE, SNAPSHOT_LOG, Clock.systemUTC());
        SearchCommand search = new SearchCommand((g, t, b) -> List.of(), NO_METADATA, new Tokenizer(Set.of()));
        AtomicInteger attempts = new AtomicInteger();
        QueryRole role = new QueryRole(WORKER, IndexDesign.LOCAL, Duration.ofMillis(40), Duration.ofSeconds(10),
                refresher, search, NO_METADATA, listener -> {
                    if (attempts.incrementAndGet() == 1) throw new IllegalStateException("temporary broker failure");
                }, UnaryOperator.identity());

        assertThrows(IllegalStateException.class, role::start);
        assertEquals(RoleState.STOPPED, role.state());
        try {
            role.start();
            await(() -> role.state() == RoleState.ACTIVE);
            assertEquals(2, attempts.get());
        } finally {
            role.stop();
            await(() -> role.state() == RoleState.STOPPED);
        }
    }

    @Test
    void reportsLaggingWhenNotifiedBatchHasNotEnteredSnapshotWithinMaxLag() throws InterruptedException {
        FakeBatches batches = new FakeBatches();
        batches.publish(1, "batch-1", List.of(1342));
        MutableClock clock = new MutableClock(Instant.parse("2026-12-05T10:00:00Z"));
        SnapshotRefresher refresher = new SnapshotRefresher(
                batches, NO_METADATA, GridHealth.NONE, SNAPSHOT_LOG, clock);
        SearchCommand search = new SearchCommand((g, t, b) -> List.of(), NO_METADATA, new Tokenizer(Set.of()));
        AtomicReference<Consumer<BatchPublished>> topicListener = new AtomicReference<>();
        QueryRole role = new QueryRole(
                WORKER, IndexDesign.LOCAL, Duration.ofHours(1), Duration.ofSeconds(10),
                refresher, search, NO_METADATA, topicListener::set, UnaryOperator.identity());

        role.start();
        await(() -> role.state() == RoleState.ACTIVE);
        assertTrue(role.readiness().ready());

        batches.failing = true;
        topicListener.get().accept(new BatchPublished("batch-2", 1, 10, clock.instant()));
        clock.advance(Duration.ofSeconds(15));

        ReadinessStatus lagging = role.readiness();
        assertFalse(lagging.ready());
        assertEquals(15L, lagging.lagSeconds());
        assertTrue(lagging.reasons().contains(ReadinessStatus.LAGGING));

        batches.failing = false;
        batches.publish(1, "batch-2", List.of(84));
        refresher.refresh();

        ReadinessStatus recovered = role.readiness();
        assertTrue(recovered.ready());
        assertEquals(0L, recovered.lagSeconds());
        assertEquals(List.of(), recovered.reasons());

        role.stop();
        await(() -> role.state() == RoleState.STOPPED);
    }

    @Test
    void reportsGridNotJoinedAndGridDegradedAndClearsDegradationOnGenerationSwitch() throws InterruptedException {
        FakeBatches batches = new FakeBatches();
        batches.publish(1, "batch-1", List.of(1342));
        FakeGridHealth health = new FakeGridHealth();
        MetadataReader metadata = new MetadataReader() {
            @Override
            public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
                return List.of();
            }

            @Override
            public Map<Integer, BookFilter> filters(int generation, Collection<Integer> bookIds) {
                return Map.of(1342, new BookFilter(List.of("austen"), List.of("en"), 1998));
            }
        };
        SnapshotRefresher refresher = new SnapshotRefresher(
                batches, metadata, health, SNAPSHOT_LOG, Clock.systemUTC());
        SearchCommand search = new SearchCommand((g, t, b) -> List.of(), metadata, new Tokenizer(Set.of()));
        QueryRole role = new QueryRole(
                WORKER, IndexDesign.GRID, Duration.ofHours(1), Duration.ofSeconds(10),
                refresher, search, metadata, listener -> { }, UnaryOperator.identity());

        role.start();
        await(() -> role.state() == RoleState.ACTIVE);
        assertTrue(role.readiness().ready());

        health.joined = false;
        ReadinessStatus notJoined = role.readiness();
        assertFalse(notJoined.ready());
        assertTrue(notJoined.reasons().contains(ReadinessStatus.GRID_NOT_JOINED));
        assertThrows(QueryNotReadyException.class, role::requireServeableSnapshot);

        health.joined = true;
        health.partitionLost = true;
        refresher.refresh();
        ReadinessStatus degraded = role.readiness();
        assertFalse(degraded.ready());
        assertTrue(degraded.reasons().contains(ReadinessStatus.GRID_DEGRADED));
        assertEquals(List.of(1), batches.markedDegraded);
        assertThrows(QueryNotReadyException.class, role::requireServeableSnapshot);

        health.partitionLost = false;
        batches.publish(2, "batch-2", List.of(1342));
        batches.generation = 2;
        batches.degraded = false;
        refresher.refresh();

        ReadinessStatus rebuilt = role.readiness();
        assertTrue(rebuilt.ready());
        assertEquals(2, rebuilt.generation());
        assertEquals(List.of(), rebuilt.reasons());

        role.stop();
        await(() -> role.state() == RoleState.STOPPED);
    }

    @Test
    void marksGridDegradedWithoutPublishingIncompleteSnapshotWhenClusterIsSafe() {
        FakeBatches batches = new FakeBatches();
        batches.publish(1, "batch-1", List.of(1342, 84));
        FakeGridHealth health = new FakeGridHealth();
        MetadataReader incompleteMetadata = new MetadataReader() {
            @Override
            public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
                return List.of();
            }

            @Override
            public Map<Integer, BookFilter> filters(int generation, Collection<Integer> bookIds) {
                return Map.of(1342, new BookFilter(List.of("austen"), List.of("en"), 1998));
            }
        };
        SnapshotRefresher refresher = new SnapshotRefresher(
                batches, incompleteMetadata, health, SNAPSHOT_LOG, Clock.systemUTC());

        refresher.refresh();

        assertTrue(refresher.current().isEmpty());
        assertTrue(refresher.isGridDegraded());
        assertEquals(List.of(1), batches.markedDegraded);
    }

    @Test
    void ignoresAnnouncementsDeliveredWhileStoppedAndResetsDegradedReportingOnClear() throws InterruptedException {
        FakeBatches batches = new FakeBatches();
        batches.publish(1, "batch-1", List.of(1342));
        MutableClock clock = new MutableClock(Instant.parse("2026-12-05T10:00:00Z"));
        SnapshotRefresher refresher = new SnapshotRefresher(
                batches, NO_METADATA, GridHealth.NONE, SNAPSHOT_LOG, clock);
        SearchCommand search = new SearchCommand((g, t, b) -> List.of(), NO_METADATA, new Tokenizer(Set.of()));
        AtomicReference<Consumer<BatchPublished>> topicListener = new AtomicReference<>();
        QueryRole role = new QueryRole(
                WORKER, IndexDesign.LOCAL, Duration.ofHours(1), Duration.ofSeconds(10),
                refresher, search, NO_METADATA, topicListener::set, UnaryOperator.identity());

        role.start();
        await(() -> role.state() == RoleState.ACTIVE);
        role.stop();
        await(() -> role.state() == RoleState.STOPPED);

        topicListener.get().accept(new BatchPublished("batch-2", 1, 5, clock.instant()));
        clock.advance(Duration.ofSeconds(30));

        assertEquals(0L, refresher.lagSeconds());
    }

    @Test
    void stopClosesMetadataAndGridHealthResourcesBeforeStoppedAndSupportsRestart() throws InterruptedException {
        FakeBatches batches = new FakeBatches();
        batches.publish(1, "batch-1", List.of(1342));
        AtomicInteger metadataClosed = new AtomicInteger();
        AtomicInteger healthClosed = new AtomicInteger();
        FakeGridHealth health = new FakeGridHealth() {
            @Override
            public void close() {
                healthClosed.incrementAndGet();
            }
        };
        MetadataReader closableMetadata = new MetadataReader() {
            @Override
            public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
                return List.of();
            }

            @Override
            public Map<Integer, BookFilter> filters(int generation, Collection<Integer> bookIds) {
                return Map.of(1342, new BookFilter(List.of("austen"), List.of("en"), 1998));
            }

            @Override
            public void close() {
                metadataClosed.incrementAndGet();
            }
        };
        SnapshotRefresher refresher = new SnapshotRefresher(
                batches, closableMetadata, health, SNAPSHOT_LOG, Clock.systemUTC());
        SearchCommand search = new SearchCommand((g, t, b) -> List.of(), closableMetadata, new Tokenizer(Set.of()));
        QueryRole role = new QueryRole(
                WORKER, IndexDesign.GRID, Duration.ofHours(1), Duration.ofSeconds(10),
                refresher, search, closableMetadata, listener -> { }, UnaryOperator.identity());

        role.start();
        await(() -> role.state() == RoleState.ACTIVE);
        role.stop();
        await(() -> role.state() == RoleState.STOPPED);
        assertEquals(1, metadataClosed.get());
        assertEquals(1, healthClosed.get());

        role.start();
        await(() -> role.state() == RoleState.ACTIVE);
        assertTrue(role.readiness().ready());
        role.stop();
        await(() -> role.state() == RoleState.STOPPED);
        assertEquals(2, metadataClosed.get());
        assertEquals(2, healthClosed.get());
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for QueryRole condition");
            }
            Thread.sleep(15L);
        }
    }

    private static class FakeGridHealth implements GridHealth {

        private volatile boolean joined = true;
        private volatile boolean clusterSafe = true;
        private volatile boolean partitionLost;
        private volatile boolean metadataComplete = true;

        @Override
        public boolean enabled() {
            return true;
        }

        @Override
        public boolean joined() {
            return joined;
        }

        @Override
        public boolean clusterSafe() {
            return clusterSafe;
        }

        @Override
        public boolean partitionLost(int generation) {
            return partitionLost;
        }

        @Override
        public boolean metadataComplete(int generation, Set<Integer> bookIds) {
            return metadataComplete;
        }
    }

    private static final class FakeBatches implements PublishedBatches {

        private final Map<Integer, Map<String, List<Integer>>> published = new HashMap<>();
        private final List<Integer> markedDegraded = new ArrayList<>();
        private volatile int generation = 1;
        private volatile boolean degraded;
        private volatile boolean failing;

        void publish(int batchGeneration, String batchId, List<Integer> bookIds) {
            published.computeIfAbsent(batchGeneration, key -> new LinkedHashMap<>()).put(batchId, bookIds);
        }

        @Override
        public int currentGeneration() {
            if (failing) {
                throw new IllegalStateException("Mongo unavailable");
            }
            return generation;
        }

        @Override
        public CurrentIndexState currentState() {
            return new CurrentIndexState(currentGeneration(), degraded);
        }

        @Override
        public List<String> publishedBatchIds(int batchGeneration) {
            return List.copyOf(published.getOrDefault(batchGeneration, Map.of()).keySet());
        }

        @Override
        public Map<String, List<Integer>> bookIds(int batchGeneration, Collection<String> batchIds) {
            Map<String, List<Integer>> books = new HashMap<>();
            batchIds.forEach(batchId -> books.put(batchId, published.get(batchGeneration).get(batchId)));
            return books;
        }

        @Override
        public boolean markDegraded(int degradedGeneration) {
            boolean changed = !degraded && generation == degradedGeneration;
            degraded = true;
            markedDegraded.add(degradedGeneration);
            return changed;
        }
    }

    private static final class MutableClock extends Clock {

        private Instant current;

        private MutableClock(Instant start) {
            this.current = start;
        }

        void advance(Duration delta) {
            current = current.plus(delta);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
