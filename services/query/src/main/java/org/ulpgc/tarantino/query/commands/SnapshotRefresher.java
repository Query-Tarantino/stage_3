package org.ulpgc.tarantino.query.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.model.BatchPublished;
import org.ulpgc.tarantino.common.operations.SnapshotLog;
import org.ulpgc.tarantino.query.model.BatchSegment;
import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.Snapshot;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.ports.BatchLoader;
import org.ulpgc.tarantino.query.ports.GridHealth;
import org.ulpgc.tarantino.query.ports.MetadataReader;
import org.ulpgc.tarantino.query.ports.PublishedBatches;
import org.ulpgc.tarantino.query.ports.PublishedBatches.CurrentIndexState;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Keeps the immutable index state (SPEC §7, §11.2, §11.3 and §12.2). Only one thread refreshes it; requests just read
 * the reference. Tracks pending published batches for readiness lag and handles grid degradation without ever serving
 * partial batches.
 */
public class SnapshotRefresher {

    private static final Logger LOGGER = LoggerFactory.getLogger(SnapshotRefresher.class);

    private final PublishedBatches batches;
    private final MetadataReader metadata;
    private final BatchLoader batchLoader;
    private final GridHealth gridHealth;
    private final SnapshotLog log;
    private final Clock clock;
    private final AtomicReference<LoadedState> state = new AtomicReference<>();
    private final Map<PendingKey, Instant> pendingBatches = new ConcurrentHashMap<>();
    private final Object degradationLock = new Object();
    private volatile Integer lastReadGeneration;
    private volatile int highestGeneration;
    private volatile Integer degradedGeneration;
    private volatile Integer degradedReportedGeneration;

    /** Design {@code local}: each new batch is loaded whole by {@code batchLoader} into the copy in memory (SPEC §11.2). */
    public SnapshotRefresher(PublishedBatches batches, BatchLoader batchLoader, SnapshotLog log, Clock clock) {
        this(batches, null, batchLoader, GridHealth.NONE, log, clock);
    }

    /** Design {@code grid}: the filter fields of each new batch's books are read through {@code metadata} (SPEC §11.3). */
    public SnapshotRefresher(PublishedBatches batches, MetadataReader metadata, GridHealth gridHealth, SnapshotLog log, Clock clock) {
        this(batches, metadata, null, gridHealth, log, clock);
    }

    private SnapshotRefresher(
            PublishedBatches batches,
            MetadataReader metadata,
            BatchLoader batchLoader,
            GridHealth gridHealth,
            SnapshotLog log,
            Clock clock) {
        this.batches = batches;
        this.metadata = metadata;
        this.batchLoader = batchLoader;
        this.gridHealth = gridHealth;
        this.log = log;
        this.clock = clock;
    }

    /** Empty until the first refresh succeeds; until then {@code query} answers {@code 503 NOT_READY}. */
    public Optional<Snapshot> current() {
        LoadedState loaded = state.get();
        return loaded == null ? Optional.empty() : Optional.of(loaded.snapshot());
    }

    /** Current immutable in-memory index copy in design {@code local}, or empty before load or in design {@code grid}. */
    public Optional<LocalIndexCopy> localCopy() {
        return Optional.ofNullable(state.get()).flatMap(LoadedState::loadedCopy);
    }

    /** Atomic snapshot and local copy pair held by this refresher, or empty before the first load or after clear. */
    public Optional<LoadedState> currentState() {
        return Optional.ofNullable(state.get());
    }

    /**
     * Records a {@code BatchPublished} notification so readiness tracks lag even before the refresh finishes. It looks at
     * the snapshot again after recording it, so a refresh that loads the batch meanwhile never leaves it pending.
     */
    public void noticePublished(BatchPublished batch) {
        PendingKey key = new PendingKey(batch.generation(), batch.batchId());
        if (searchable(key)) {
            return;
        }
        Instant seenAt = batch.publishedAt() != null && batch.publishedAt().isBefore(clock.instant())
                ? batch.publishedAt()
                : clock.instant();
        pendingBatches.putIfAbsent(key, seenAt);
        if (searchable(key)) {
            pendingBatches.remove(key);
        }
    }

    private boolean searchable(PendingKey key) {
        return current().filter(snapshot -> snapshot.generation() == key.generation() && snapshot.batchIds().contains(key.batchId()))
                .isPresent();
    }

    /** Age in seconds of the oldest known published batch not yet searchable here, or 0 when caught up (SPEC §12.2). */
    public long lagSeconds() {
        Integer generation = lastReadGeneration;
        Instant now = clock.instant();
        Instant oldest = null;
        for (Map.Entry<PendingKey, Instant> entry : pendingBatches.entrySet()) {
            if (generation != null && entry.getKey().generation() != generation) {
                continue;
            }
            if (oldest == null || entry.getValue().isBefore(oldest)) {
                oldest = entry.getValue();
            }
        }
        return oldest == null ? 0L : Math.max(0L, Duration.between(oldest, now).toSeconds());
    }

    /** Whether a state exists for the last generation read from MongoDB (SPEC §12.2). */
    public boolean hasStateForLastGeneration() {
        Snapshot snapshot = current().orElse(null);
        Integer generation = lastReadGeneration;
        return snapshot != null && (generation == null || snapshot.generation() == generation);
    }

    public boolean isGridNotJoined() {
        return gridHealth.enabled() && !gridHealth.joined();
    }

    public boolean isGridDegraded() {
        if (!gridHealth.enabled()) {
            return false;
        }
        Integer generation = activeGeneration();
        if (generation == null) {
            return degradedGeneration != null;
        }
        return (degradedGeneration != null && degradedGeneration.equals(generation))
                || gridHealth.partitionLost(generation);
    }

    /** Releases the current state and local copy when {@code QueryRole.stop()} finishes (SPEC §13.3). */
    public void clear() {
        synchronized (degradationLock) {
            state.set(null);
            pendingBatches.clear();
            lastReadGeneration = null;
            highestGeneration = 0;
            degradedGeneration = null;
            degradedReportedGeneration = null;
        }
    }

    /** Releases any external grid health listeners owned by this refresher when {@code QueryRole.stop()} finishes. */
    public void closeResources() {
        gridHealth.close();
    }

    public void refresh() {
        CurrentIndexState pointer = batches.currentState();
        int generation = pointer.generation();
        synchronized (degradationLock) {
            if (generation < highestGeneration) {
                return;
            }
            highestGeneration = generation;
            lastReadGeneration = generation;
            if (degradedGeneration != null
                    && generation > degradedGeneration
                    && !pointer.degraded()
                    && !gridHealth.partitionLost(generation)) {
                degradedGeneration = null;
                degradedReportedGeneration = null;
            }
        }
        if (gridHealth.enabled() && (pointer.degraded() || gridHealth.partitionLost(generation))) {
            markDegradedSafely(generation, pointer.degraded());
        }
        LoadedState existingState = state.get();
        Snapshot base = existingState != null && existingState.snapshot().generation() == generation
                ? existingState.snapshot()
                : Snapshot.empty(generation);
        List<String> publishedIds = batches.publishedBatchIds(generation);
        Instant now = clock.instant();
        List<String> newBatches = publishedIds.stream()
                .filter(batchId -> !base.batchIds().contains(batchId))
                .toList();
        newBatches.forEach(batchId -> pendingBatches.putIfAbsent(new PendingKey(generation, batchId), now));

        if (newBatches.isEmpty() && existingState != null && existingState.snapshot().equals(base)) {
            checkGridCompleteness(base, pointer.degraded());
            return;
        }

        long loadStarted = System.nanoTime();
        Map<String, List<Integer>> newBooks = newBatches.isEmpty() ? Map.of() : batches.bookIds(generation, newBatches);
        Snapshot next;
        LocalIndexCopy nextCopy = null;
        Map<String, Long> batchLoadMillis = new LinkedHashMap<>();
        long loadMillis;
        if (batchLoader != null) {
            LocalIndexCopy baseCopy = existingState != null && existingState.localCopy() != null
                    && existingState.localCopy().generation() == generation
                    ? existingState.localCopy()
                    : LocalIndexCopy.empty(generation);
            Map<String, BatchSegment> loadedSegments = new LinkedHashMap<>();
            Map<Integer, BookFilter> newFilters = new HashMap<>();
            for (String batchId : newBatches) {
                long batchStarted = System.nanoTime();
                List<Integer> bookIds = newBooks.getOrDefault(batchId, List.of());
                BatchSegment segment = batchLoader.load(generation, batchId, bookIds);
                requireWhole(batchId, bookIds, segment);
                loadedSegments.put(batchId, segment);
                newFilters.putAll(segment.filters());
                batchLoadMillis.put(batchId, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - batchStarted));
            }
            nextCopy = baseCopy.withBatches(loadedSegments);
            next = base.with(newBooks, newFilters);
            loadMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - loadStarted);
        } else {
            List<Integer> allNewBookIds = newBooks.values().stream().flatMap(List::stream).distinct().toList();
            Map<Integer, BookFilter> newFilters = allNewBookIds.isEmpty() ? Map.of() : metadata.filters(generation, allNewBookIds);
            if (gridHealth.enabled() && newFilters.size() < allNewBookIds.size()) {
                if (gridHealth.clusterSafe()) {
                    markDegradedSafely(generation, pointer.degraded());
                    return;
                }
                throw new IllegalStateException("Incomplete grid metadata for generation " + generation);
            }
            next = base.with(newBooks, newFilters);
            loadMillis = gridHealth.enabled() ? 0L : TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - loadStarted);
        }

        synchronized (degradationLock) {
            if (generation < highestGeneration) {
                return;
            }
            state.set(new LoadedState(next, nextCopy));
        }

        pendingBatches.keySet().removeIf(key -> key.generation() != generation || next.batchIds().contains(key.batchId()));
        checkGridCompleteness(next, pointer.degraded());
        newBatches.forEach(batchId -> log.write(
                batchId, generation, next.indexVersion(), batchLoadMillis.getOrDefault(batchId, loadMillis)));
    }

    /**
     * A batch is shown once it is loaded whole, never a part (SPEC §11.2): one that lacks the metadata of a book of its
     * {@code book_ids} fails the refresh, which keeps the previous state and leaves the batch pending.
     */
    private static void requireWhole(String batchId, List<Integer> bookIds, BatchSegment segment) {
        List<Integer> withoutMetadata = bookIds.stream().filter(bookId -> !segment.books().containsKey(bookId)).toList();
        if (!withoutMetadata.isEmpty()) {
            throw new IllegalStateException("Batch " + batchId + " lacks the metadata of books " + withoutMetadata);
        }
    }

    /** A refresh that keeps the previous snapshot on transient MongoDB or Hazelcast errors (SPEC §11.3 and §12.2). */
    public void refreshOrKeep() {
        try {
            refresh();
        } catch (RuntimeException exception) {
            LOGGER.warn("Kept the previous snapshot: {}", exception.getMessage());
        }
    }

    private void checkGridCompleteness(Snapshot snapshot, boolean pointerDegraded) {
        if (!gridHealth.enabled()) {
            return;
        }
        int generation = snapshot.generation();
        if (pointerDegraded || gridHealth.partitionLost(generation)) {
            markDegradedSafely(generation, pointerDegraded);
            return;
        }
        if (gridHealth.clusterSafe() && !gridHealth.metadataComplete(generation, snapshot.bookIds())) {
            markDegradedSafely(generation, false);
        }
    }

    void markDegradedSafely(int generation, boolean alreadyMarkedInMongo) {
        synchronized (degradationLock) {
            if (generation < highestGeneration) {
                return;
            }
            degradedGeneration = generation;
            if (alreadyMarkedInMongo) {
                degradedReportedGeneration = generation;
                return;
            }
            if (Integer.valueOf(generation).equals(degradedReportedGeneration)) {
                return;
            }
            try {
                batches.markDegraded(generation);
                degradedReportedGeneration = generation;
            } catch (RuntimeException exception) {
                LOGGER.warn("Could not mark generation {} degraded in MongoDB yet: {}", generation, exception.getMessage());
            }
        }
    }

    private Integer activeGeneration() {
        Snapshot snapshot = current().orElse(null);
        if (snapshot != null) {
            return snapshot.generation();
        }
        return lastReadGeneration;
    }

    /** Atomic pair of the published {@link Snapshot} and, in design {@code local}, its {@link LocalIndexCopy}. */
    public record LoadedState(Snapshot snapshot, LocalIndexCopy localCopy) {

        /** The local copy of design {@code local}, or empty in design {@code grid}. */
        public Optional<LocalIndexCopy> loadedCopy() {
            return Optional.ofNullable(localCopy);
        }
    }

    private record PendingKey(int generation, String batchId) {
    }
}
