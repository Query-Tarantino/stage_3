package org.ulpgc.tarantino.query.commands;

import org.ulpgc.tarantino.query.model.BatchSegment;
import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.Snapshot;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.ports.BatchLoader;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Design {@code local}: each new batch is loaded whole into a new copy of the generation's index in memory (SPEC §11.2). */
final class LocalBatchIntake implements BatchIntake {

    private final BatchLoader loader;

    LocalBatchIntake(BatchLoader loader) {
        this.loader = loader;
    }

    @Override
    public Optional<Intake> take(Snapshot base, Optional<LocalIndexCopy> current, List<String> newBatches,
                                 Map<String, List<Integer>> newBooks) {
        Map<String, BatchSegment> segments = new LinkedHashMap<>();
        Map<Integer, BookFilter> filters = new HashMap<>();
        Map<String, Long> loadMillis = new LinkedHashMap<>();
        for (String batchId : newBatches) {
            long started = System.nanoTime();
            List<Integer> bookIds = newBooks.getOrDefault(batchId, List.of());
            BatchSegment segment = loader.load(base.generation(), batchId, bookIds);
            requireWhole(batchId, bookIds, segment);
            segments.put(batchId, segment);
            filters.putAll(segment.filters());
            loadMillis.put(batchId, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        }
        LocalIndexCopy copy = current.orElseGet(() -> LocalIndexCopy.empty(base.generation())).withBatches(segments);
        return Optional.of(new Intake(base.with(newBooks, filters), Optional.of(copy), loadMillis));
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
}
