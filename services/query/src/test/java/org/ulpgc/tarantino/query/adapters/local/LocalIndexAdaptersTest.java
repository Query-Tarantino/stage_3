package org.ulpgc.tarantino.query.adapters.local;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.SnapshotLog;
import org.ulpgc.tarantino.common.operations.TaskLog;
import org.ulpgc.tarantino.common.terms.Tokenizer;
import org.ulpgc.tarantino.query.commands.SearchCommand;
import org.ulpgc.tarantino.query.commands.SnapshotRefresher;
import org.ulpgc.tarantino.query.model.BatchSegment;
import org.ulpgc.tarantino.query.model.BatchSegment.CompactPostings;
import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.QueryNotReadyException;
import org.ulpgc.tarantino.query.model.SearchContext;
import org.ulpgc.tarantino.query.model.SearchOutcome;
import org.ulpgc.tarantino.query.model.SearchQuery;
import org.ulpgc.tarantino.query.model.SearchResult;
import org.ulpgc.tarantino.query.model.Snapshot;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.ports.BatchLoader;
import org.ulpgc.tarantino.query.ports.GridHealth;
import org.ulpgc.tarantino.query.ports.MetadataReader;
import org.ulpgc.tarantino.query.ports.PostingsReader;
import org.ulpgc.tarantino.query.ports.PublishedBatches;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalIndexAdaptersTest {

    private static final WorkerIdentity WORKER = new WorkerIdentity("n1-w1", "n1");
    private static final MetadataReader NO_METADATA = (generation, bookIds) -> List.of();
    private static final BookDetails PRIDE_AND_PREJUDICE = new BookDetails(1342, "Pride and Prejudice", "Jane Austen", "en",
            List.of("en"), 1998, 1813);
    private static final BookDetails FRANKENSTEIN = new BookDetails(84, "Frankenstein", "Mary Shelley", "en", List.of("en", "fr"),
            1993, 1818);

    @Test
    void aReaderPinnedToACopyKeepsReadingItWhenTheNextGenerationIsSwappedIn() {
        LocalIndexCopy first = LocalIndexCopy.empty(1).withBatches(Map.of("batch-1", new BatchSegment(
                Map.of("pride", new CompactPostings(new int[] {1342}, new int[] {55})),
                Map.of(1342, new BookDetails(1342, "Pride and Prejudice", "Jane Austen", "en", List.of("en"), 1998, 1813)),
                Map.of(1342, new BookFilter(List.of("jane", "austen"), List.of("en"), 1998)))));
        AtomicReference<LocalIndexCopy> served = new AtomicReference<>(first);
        LocalPostingsReader postings = new LocalPostingsReader(() -> Optional.of(served.get()), WORKER, new TaskLog(WORKER));
        LocalMetadataReader metadata = new LocalMetadataReader(() -> Optional.of(served.get()));
        PostingsReader pinnedPostings = postings.pinned(first);
        MetadataReader pinnedMetadata = metadata.pinned(first);

        served.set(LocalIndexCopy.empty(2));

        assertEquals(List.of(1342), pinnedPostings.postings(1, List.of("pride"), List.of("batch-1")).getFirst().bookIds());
        assertEquals(List.of(1342), pinnedMetadata.results(1, List.of(1342)).stream().map(SearchResult::bookId).toList());
        assertThrows(QueryNotReadyException.class, () -> metadata.results(1, List.of(1342)));
    }

    @Test
    void aBatchWithoutTheMetadataOfOneOfItsBooksIsNotShownUntilItIsWhole() {
        FakeBatches batches = new FakeBatches();
        batches.publish(1, "batch-1", List.of(1342, 84));
        AtomicBoolean frankensteinWritten = new AtomicBoolean();
        BatchLoader loader = (generation, batchId, bookIds) -> new BatchSegment(
                Map.of("pride", new CompactPostings(new int[] {84, 1342}, new int[] {2, 55})),
                frankensteinWritten.get() ? Map.of(1342, PRIDE_AND_PREJUDICE, 84, FRANKENSTEIN) : Map.of(1342, PRIDE_AND_PREJUDICE),
                Map.of());
        SnapshotRefresher refresher = new SnapshotRefresher(
                batches, NO_METADATA, loader, GridHealth.NONE, new SnapshotLog(WORKER), Clock.systemUTC());

        refresher.refreshOrKeep();
        assertTrue(refresher.current().isEmpty());

        frankensteinWritten.set(true);
        refresher.refreshOrKeep();
        assertEquals(Set.of(1342, 84), refresher.current().orElseThrow().bookIds());
    }

    @Test
    void aPageWithABookWithoutMetadataIsUnavailableAsInDesignGrid() {
        LocalIndexCopy copy = LocalIndexCopy.empty(1).withBatches(Map.of("batch-1", new BatchSegment(
                Map.of(), Map.of(1342, PRIDE_AND_PREJUDICE), Map.of())));
        LocalMetadataReader metadata = new LocalMetadataReader(() -> Optional.of(copy));

        ProblemException unavailable = assertThrows(ProblemException.class, () -> metadata.results(1, List.of(1342, 84)));

        assertEquals(ProblemCode.DEPENDENCY_UNAVAILABLE, unavailable.code());
    }

    @Test
    void loadsBatchesAtomicallyAndServesSearchesPurelyFromMemory() {
        FakeBatches batches = new FakeBatches();
        batches.publish(1, "batch-1", List.of(1342, 84));
        AtomicInteger loaderCalls = new AtomicInteger();
        BatchLoader loader = (generation, batchId, bookIds) -> {
            loaderCalls.incrementAndGet();
            if ("batch-1".equals(batchId)) {
                return new BatchSegment(
                        Map.of(
                                "pride", new CompactPostings(new int[] {84, 1342}, new int[] {2, 55}),
                                "prejudice", new CompactPostings(new int[] {1342}, new int[] {11})),
                        Map.of(
                                1342, new BookDetails(1342, "Pride and Prejudice", "Jane Austen",
                                        "en", List.of("en"), 1998, 1813),
                                84, new BookDetails(84, "Frankenstein", "Mary Shelley",
                                        "en", List.of("en", "fr"), 1993, 1818)),
                        Map.of(
                                1342, new BookFilter(List.of("jane", "austen"), List.of("en"), 1998),
                                84, new BookFilter(List.of("mary", "shelley"), List.of("en", "fr"), 1993)));
            }
            throw new IllegalStateException("Simulated batch read failure");
        };

        List<String> taskLines = new ArrayList<>();
        TaskLog taskLog = new TaskLog(WORKER) {
            @Override
            public void write(String name, String requestId, String term, int postings, long tookMicros) {
                taskLines.add(name + ":" + requestId + ":" + term + ":" + postings);
            }
        };
        SnapshotRefresher refresher = new SnapshotRefresher(
                batches, NO_METADATA, loader, GridHealth.NONE, new SnapshotLog(WORKER), Clock.systemUTC());
        refresher.refresh();

        LocalPostingsReader postingsReader = new LocalPostingsReader(refresher::localCopy, WORKER, taskLog);
        LocalMetadataReader metadataReader = new LocalMetadataReader(refresher::localCopy);
        SearchCommand search = new SearchCommand(postingsReader, metadataReader, new Tokenizer(Set.of()));

        Snapshot snapshot = refresher.current().orElseThrow();
        int callsAfterRefresh = loaderCalls.get();

        SearchOutcome traced = search.execute(
                snapshot,
                new SearchQuery("pride prejudice", "Austen", List.of("austen"), "en", 1998, 0, 20),
                new SearchContext("req-42", true),
                WORKER.workerId());

        assertEquals(callsAfterRefresh, loaderCalls.get());
        assertEquals(1, traced.response().total());
        assertEquals(1342, traced.response().results().getFirst().bookId());
        assertEquals(List.of("n1-w1"), traced.computedBy());
        assertEquals(2, taskLines.size());
        assertTrue(taskLines.contains("local-postings:req-42:pride:2"));
        assertTrue(taskLines.contains("local-postings:req-42:prejudice:1"));

        assertEquals(
                Optional.of(new BookDetails(1342, "Pride and Prejudice", "Jane Austen", "en", List.of("en"), 1998, 1813)),
                metadataReader.bookDetails(1, 1342));

        batches.publish(1, "batch-2", List.of(11));
        refresher.refreshOrKeep();
        assertEquals(Set.of("batch-1"), refresher.current().orElseThrow().batchIds());
        assertEquals(Set.of("batch-1"), refresher.localCopy().orElseThrow().segments().keySet());

        refresher.clear();
        assertTrue(refresher.localCopy().isEmpty());
    }

    @Test
    void replacesLocalCopyWhenGenerationChanges() {
        FakeBatches batches = new FakeBatches();
        batches.publish(1, "b1", List.of(1342));
        BatchLoader loader = (generation, batchId, bookIds) -> generation == 1
                ? new BatchSegment(
                        Map.of("old", new CompactPostings(new int[] {1342}, new int[] {3})),
                        Map.of(1342, new BookDetails(1342, "Old", "A", "en", List.of("en"), 1998, null)),
                        Map.of(1342, new BookFilter(List.of("a"), List.of("en"), 1998)))
                : new BatchSegment(
                        Map.of("fresh", new CompactPostings(new int[] {84}, new int[] {7})),
                        Map.of(84, new BookDetails(84, "Fresh", "B", "fr", List.of("fr"), 2001, null)),
                        Map.of(84, new BookFilter(List.of("b"), List.of("fr"), 2001)));
        SnapshotRefresher refresher = new SnapshotRefresher(
                batches, NO_METADATA, loader, GridHealth.NONE, new SnapshotLog(WORKER), Clock.systemUTC());

        refresher.refresh();
        batches.publish(2, "b2", List.of(84));
        batches.generation = 2;
        refresher.refresh();

        LocalPostingsReader postingsReader = new LocalPostingsReader(refresher::localCopy, WORKER, new TaskLog(WORKER));
        LocalMetadataReader metadataReader = new LocalMetadataReader(refresher::localCopy);
        Snapshot snapshot = refresher.current().orElseThrow();

        assertEquals(2, snapshot.generation());
        assertEquals(List.of(), postingsReader.postings(2, List.of("old"), Set.of("b2")));
        assertEquals(1, postingsReader.postings(2, List.of("fresh"), Set.of("b2")).size());
        assertEquals(Optional.empty(), metadataReader.bookDetails(2, 1342));
        assertTrue(metadataReader.bookDetails(2, 84).isPresent());
    }

    @Test
    void rejectsMismatchedCompactPostingArrays() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompactPostings(new int[] {1342, 84}, new int[] {5}));
    }

    private static final class FakeBatches implements PublishedBatches {

        private final Map<Integer, Map<String, List<Integer>>> published = new HashMap<>();
        private int generation = 1;

        void publish(int batchGeneration, String batchId, List<Integer> bookIds) {
            published.computeIfAbsent(batchGeneration, key -> new LinkedHashMap<>()).put(batchId, bookIds);
        }

        @Override
        public int currentGeneration() {
            return generation;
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
    }
}
