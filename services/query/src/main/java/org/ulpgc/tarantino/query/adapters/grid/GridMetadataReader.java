package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import org.ulpgc.tarantino.common.grid.GridBookMetadata;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.SearchResult;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.ports.MetadataReader;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Reads book metadata from {@code metadata-g<n>} in design {@code grid} (SPEC §4.2 and §11.3). Refresh filter reads
 * run on a single-thread executor with a persistent single-flight guard so repeated refresh timeouts never accumulate
 * blocked tasks or threads.
 */
public class GridMetadataReader implements MetadataReader {

    private static final String REFRESH_THREAD = "grid-metadata-refresh";

    private final Supplier<HazelcastInstance> hazelcast;
    private final Duration peerTimeout;
    private final ExecutorService refreshExecutor;
    private final AtomicBoolean refreshInFlight = new AtomicBoolean();

    public GridMetadataReader(Supplier<HazelcastInstance> hazelcast, Duration peerTimeout) {
        this.hazelcast = hazelcast;
        this.peerTimeout = peerTimeout;
        this.refreshExecutor = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name(REFRESH_THREAD).daemon(true).factory());
    }

    @Override
    public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
        if (bookIds.isEmpty()) {
            return List.of();
        }
        try {
            Map<Integer, GridBookMetadata> found = map(generation).getAll(new HashSet<>(bookIds));
            List<SearchResult> results = new ArrayList<>(found.size());
            for (GridBookMetadata book : found.values()) {
                results.add(toSearchResult(book));
            }
            return results;
        } catch (RuntimeException failure) {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Grid metadata read failed");
        }
    }

    @Override
    public Optional<BookDetails> bookDetails(int generation, int bookId) {
        try {
            GridBookMetadata book = map(generation).get(bookId);
            return Optional.ofNullable(book).map(GridMetadataReader::toBookDetails);
        } catch (RuntimeException failure) {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Grid metadata read failed");
        }
    }

    @Override
    public Map<Integer, BookFilter> filters(int generation, Collection<Integer> bookIds) {
        if (bookIds.isEmpty()) {
            return Map.of();
        }
        if (!refreshInFlight.compareAndSet(false, true)) {
            throw new IllegalStateException("Previous grid metadata refresh is still in flight");
        }
        Set<Integer> keys = new HashSet<>(bookIds);
        Future<Map<Integer, BookFilter>> future = refreshExecutor.submit(() -> loadFilters(generation, keys));
        try {
            return future.get(peerTimeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading grid metadata filters", interrupted);
        } catch (TimeoutException timeout) {
            throw new IllegalStateException("Timed out reading grid metadata filters", timeout);
        } catch (ExecutionException execution) {
            throw new IllegalStateException("Failed reading grid metadata filters", execution.getCause());
        }
    }

    private Map<Integer, BookFilter> loadFilters(int generation, Set<Integer> keys) {
        try {
            Map<Integer, GridBookMetadata> found = map(generation).getAll(keys);
            Map<Integer, BookFilter> filters = new HashMap<>(found.size());
            found.forEach((bookId, book) -> filters.put(bookId,
                    new BookFilter(book.authorTerms(), book.languages(), book.year())));
            return filters;
        } finally {
            refreshInFlight.set(false);
        }
    }

    private IMap<Integer, GridBookMetadata> map(int generation) {
        return hazelcast.get().getMap(GridContracts.metadata(generation));
    }

    private static SearchResult toSearchResult(GridBookMetadata book) {
        String language = book.languages().isEmpty() ? null : book.languages().getFirst();
        return new SearchResult(book.bookId(), book.title(), book.author(), language, book.year());
    }

    private static BookDetails toBookDetails(GridBookMetadata book) {
        String language = book.languages().isEmpty() ? null : book.languages().getFirst();
        return new BookDetails(book.bookId(), book.title(), book.author(), language, book.languages(),
                book.year(), book.originalYear());
    }
}
