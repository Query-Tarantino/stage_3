package org.ulpgc.tarantino.query.commands;

import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.Snapshot;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.ports.GridHealth;
import org.ulpgc.tarantino.query.ports.MetadataReader;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Design {@code grid}: the state only takes the filter fields of the new books, read through {@code metadata}; the index
 * stays in the grid (SPEC §11.3). Fewer fields than books is a degraded index while the cluster is safe, and a transient
 * error while partitions move.
 */
final class GridBatchIntake implements BatchIntake {

    private static final long NOTHING_LOADED = 0L;

    private final MetadataReader metadata;
    private final GridHealth health;

    GridBatchIntake(MetadataReader metadata, GridHealth health) {
        this.metadata = metadata;
        this.health = health;
    }

    @Override
    public Optional<Intake> take(Snapshot base, Optional<LocalIndexCopy> current, List<String> newBatches,
                                 Map<String, List<Integer>> newBooks) {
        long started = System.nanoTime();
        List<Integer> bookIds = newBooks.values().stream().flatMap(List::stream).distinct().toList();
        Map<Integer, BookFilter> filters = bookIds.isEmpty() ? Map.of() : metadata.filters(base.generation(), bookIds);
        if (health.enabled() && filters.size() < bookIds.size()) {
            if (health.clusterSafe()) {
                return Optional.empty();
            }
            throw new IllegalStateException("Incomplete grid metadata for generation " + base.generation());
        }
        long millis = health.enabled() ? NOTHING_LOADED : TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        Map<String, Long> loadMillis = newBatches.stream().collect(Collectors.toMap(Function.identity(), batchId -> millis));
        return Optional.of(new Intake(base.with(newBooks, filters), Optional.empty(), loadMillis));
    }
}
