package org.ulpgc.tarantino.query.commands;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.IndexVersion;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.SnapshotLog;
import org.ulpgc.tarantino.common.roles.RoleState;
import org.ulpgc.tarantino.common.terms.Tokenizer;
import org.ulpgc.tarantino.query.adapters.local.LocalMetadataReader;
import org.ulpgc.tarantino.query.adapters.local.LocalPostingsReader;
import org.ulpgc.tarantino.query.model.BatchSegment;
import org.ulpgc.tarantino.query.model.BatchSegment.CompactPostings;
import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.QueryPlacement;
import org.ulpgc.tarantino.query.model.QueryPlacement.GridPublishedCounts;
import org.ulpgc.tarantino.query.model.QueryPlacement.LocalCounts;
import org.ulpgc.tarantino.query.model.QueryPlacement.TermPlacement;
import org.ulpgc.tarantino.query.model.Snapshot;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.ports.BatchLoader;
import org.ulpgc.tarantino.query.ports.GridHealth;
import org.ulpgc.tarantino.query.ports.GridPlacementReader;
import org.ulpgc.tarantino.query.ports.MetadataReader;
import org.ulpgc.tarantino.query.ports.PublishedBatches;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueryPlacementTest {

    private static final WorkerIdentity WORKER = new WorkerIdentity("n1-w1", "n1");
    private static final String BATCH_ONE = "6716f0c2a1b2c3d4e5f60701";
    private static final String BATCH_TWO = "6716f0c2a1b2c3d4e5f60702";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-11-21T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void reportsLocalPlacementCountsAcrossLifecycleAndReturnsEmptyWhenInactiveOrUnloaded() throws Exception {
        CountDownLatch allowFirstRefresh = new CountDownLatch(1);
        AtomicReference<List<String>> publishedIds = new AtomicReference<>(List.of());
        PublishedBatches published = new PublishedBatches() {
            @Override
            public int currentGeneration() {
                try {
                    allowFirstRefresh.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return 1;
            }

            @Override
            public List<String> publishedBatchIds(int generation) {
                return publishedIds.get();
            }

            @Override
            public Map<String, List<Integer>> bookIds(int generation, java.util.Collection<String> batchIds) {
                Map<String, List<Integer>> all = Map.of(BATCH_ONE, List.of(10, 20), BATCH_TWO, List.of(30));
                return batchIds.stream()
                        .filter(all::containsKey)
                        .collect(java.util.stream.Collectors.toMap(id -> id, all::get));
            }
        };
        BatchLoader loader = (generation, batchId, bookIds) -> switch (batchId) {
            case BATCH_ONE -> new BatchSegment(
                    Map.of(
                            "pride", new CompactPostings(new int[] {10, 20}, new int[] {2, 1}),
                            "whale", new CompactPostings(new int[] {20}, new int[] {4})),
                    Map.of(
                            10, book(10),
                            20, book(20)),
                    Map.of(
                            10, new BookFilter(List.of("austen"), List.of("en"), 1998),
                            20, new BookFilter(List.of("melville"), List.of("en"), 1999)));
            case BATCH_TWO -> new BatchSegment(
                    Map.of("pride", new CompactPostings(new int[] {30}, new int[] {5})),
                    Map.of(30, book(30)),
                    Map.of(30, new BookFilter(List.of("shelley"), List.of("en"), 2000)));
            default -> throw new IllegalArgumentException("Unexpected batch " + batchId);
        };
        SnapshotRefresher refresher = new SnapshotRefresher(
                published, loader, new SnapshotLog(WORKER), FIXED_CLOCK);
        LocalPostingsReader postings = new LocalPostingsReader(refresher::localCopy, WORKER);
        LocalMetadataReader metadata = new LocalMetadataReader(refresher::localCopy);
        SearchCommand search = new SearchCommand(postings, metadata, new Tokenizer(Set.of()));
        QueryRole role = new QueryRole(
                WORKER, IndexDesign.LOCAL, Duration.ofMillis(20), Duration.ofSeconds(10),
                refresher, search, metadata, listener -> { }, UnaryOperator.identity());

        assertEquals(QueryPlacement.EMPTY, role.placement());
        assertEquals(Optional.empty(), role.termPlacement("pride"));

        role.start();
        assertEquals(RoleState.STARTING, role.state());
        assertEquals(QueryPlacement.EMPTY, role.placement());

        allowFirstRefresh.countDown();
        awaitState(role, RoleState.ACTIVE);

        QueryPlacement emptyGen = role.placement();
        assertEquals(IndexVersion.of(1, Set.of()), emptyGen.indexVersion());
        assertEquals(new LocalCounts(0L, 0L, 0L, 0L), emptyGen.local());
        assertNull(emptyGen.grid());

        publishedIds.set(List.of(BATCH_ONE, BATCH_TWO));
        refresher.refresh();

        QueryPlacement loaded = role.placement();
        assertEquals(IndexVersion.of(1, Set.of(BATCH_ONE, BATCH_TWO)), loaded.indexVersion());
        assertEquals(new LocalCounts(2L, 3L, 4L, 3L), loaded.local());
        assertNull(loaded.grid());
        assertEquals(Optional.empty(), role.termPlacement("pride"));

        role.stop();
        assertEquals(QueryPlacement.EMPTY, role.placement());
        awaitState(role, RoleState.STOPPED);
        assertEquals(QueryPlacement.EMPTY, role.placement());
    }

    @Test
    void reportsGridPublishedCountsAndTermPlacementInDesignGrid() throws Exception {
        PublishedBatches published = new PublishedBatches() {
            @Override
            public int currentGeneration() {
                return 2;
            }

            @Override
            public List<String> publishedBatchIds(int generation) {
                return List.of(BATCH_ONE);
            }

            @Override
            public Map<String, List<Integer>> bookIds(int generation, java.util.Collection<String> batchIds) {
                return Map.of(BATCH_ONE, List.of(10, 20));
            }
        };
        MetadataReader metadata = new EmptyMetadataReader() {
            @Override
            public Map<Integer, BookFilter> filters(int generation, java.util.Collection<Integer> bookIds) {
                return Map.of(
                        10, new BookFilter(List.of("austen"), List.of("en"), 1998),
                        20, new BookFilter(List.of("melville"), List.of("en"), 1999));
            }
        };
        GridPlacementReader gridReader = new GridPlacementReader() {
            @Override
            public GridPublishedCounts publishedCounts(Snapshot snapshot) {
                return new GridPublishedCounts(snapshot.batchIds().size() * 10L, 42L, snapshot.bookCount());
            }

            @Override
            public Optional<TermPlacement> termPlacement(String term) {
                return Optional.of(new TermPlacement(term, 113, "n3-w1"));
            }
        };
        SnapshotRefresher refresher = new SnapshotRefresher(
                published, metadata, GridHealth.NONE, new SnapshotLog(WORKER), FIXED_CLOCK);
        SearchCommand search = new SearchCommand((gen, terms, batches) -> List.of(), metadata, new Tokenizer(Set.of()));
        QueryRole role = new QueryRole(
                WORKER, IndexDesign.GRID, Duration.ofMillis(20), Duration.ofSeconds(10),
                refresher, search, metadata, listener -> { }, task -> task, gridReader);

        assertEquals(QueryPlacement.EMPTY, role.placement());
        assertEquals(Optional.of(new TermPlacement("love", 113, "n3-w1")), role.termPlacement("love"));
        assertEquals(Optional.empty(), role.termPlacement(""));
        assertEquals(Optional.empty(), role.termPlacement("   "));
        assertEquals(Optional.empty(), role.termPlacement(null));

        role.start();
        awaitState(role, RoleState.ACTIVE);

        QueryPlacement placement = role.placement();
        assertEquals(IndexVersion.of(2, Set.of(BATCH_ONE)), placement.indexVersion());
        assertNull(placement.local());
        assertEquals(new GridPublishedCounts(10L, 42L, 2L), placement.grid());

        role.stop();
        assertEquals(QueryPlacement.EMPTY, role.placement());
        awaitState(role, RoleState.STOPPED);
    }

    @Test
    void serializesPlacementRecordsWithSection68FieldNames() throws IOException {
        JsonNode localJson = TarantinoJson.mapper().readTree(TarantinoJson.write(new LocalCounts(2L, 3L, 4L, 3L)));
        assertEquals(
                TarantinoJson.mapper().readTree("{\"batches\":2,\"entries\":3,\"postings\":4,\"books\":3}"),
                localJson);

        JsonNode gridJson = TarantinoJson.mapper().readTree(
                TarantinoJson.write(new GridPublishedCounts(702311L, 4551220L, 700L)));
        assertEquals(
                TarantinoJson.mapper().readTree(
                        "{\"published_entries_owned\":702311,\"published_postings_owned\":4551220,\"published_metadata_owned\":700}"),
                gridJson);

        JsonNode termJson = TarantinoJson.mapper().readTree(
                TarantinoJson.write(new TermPlacement("love", 113, "n3-w1")));
        assertEquals(
                TarantinoJson.mapper().readTree("{\"term\":\"love\",\"partition\":113,\"owner\":\"n3-w1\"}"),
                termJson);
    }

    private static BookDetails book(int bookId) {
        return new BookDetails(bookId, "Title " + bookId, "Author", "en", List.of("en"), 1998, 1813);
    }

    private static void awaitState(QueryRole role, RoleState expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (role.state() != expected && System.nanoTime() < deadline) {
            Thread.sleep(10L);
        }
        assertTrue(role.state() == expected, "Expected role state " + expected + " but was " + role.state());
    }

    private static class EmptyMetadataReader implements MetadataReader {
        @Override
        public List<org.ulpgc.tarantino.query.model.SearchResult> results(int generation, java.util.Collection<Integer> bookIds) {
            return List.of();
        }
    }
}
