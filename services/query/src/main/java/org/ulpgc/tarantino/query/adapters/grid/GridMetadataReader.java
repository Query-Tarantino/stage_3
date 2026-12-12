package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import org.ulpgc.tarantino.query.model.SearchContext;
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
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Reads book metadata from {@code metadata-g<n>} in design {@code grid} (SPEC §4.2 and §11.3). Page and book lookups
 * enforce {@code TARANTINO_PEER_TIMEOUT_SECONDS} and reject incomplete metadata with {@code 503 DEPENDENCY_UNAVAILABLE};
 * refresh filter reads run on a single-thread executor with a persistent single-flight guard so repeated refresh
 * timeouts never accumulate blocked tasks or threads.
 */
public class GridMetadataReader implements MetadataReader {

    private static final String REFRESH_THREAD = "grid-metadata-refresh";
    private static final String PAGE_THREAD_PREFIX = "grid-metadata-page-";
    private static final int MAX_CONCURRENT_PAGE_READS = 64;
    private static final long REFRESH_IDLE_SECONDS = 1L;
    private static final long PAGE_IDLE_SECONDS = 5L;

    private final Supplier<HazelcastInstance> hazelcast;
    private final Duration peerTimeout;
    private final Object poolsLock = new Object();
    private ExecutorService refreshExecutor;
    private ExecutorService pageExecutor;
    private final AtomicBoolean refreshInFlight = new AtomicBoolean();

    public GridMetadataReader(Supplier<HazelcastInstance> hazelcast, Duration peerTimeout) {
        this.hazelcast = hazelcast;
        this.peerTimeout = peerTimeout;
    }

    @Override
    public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
        return results(generation, bookIds, SearchContext.untraced("-"));
    }

    @Override
    public List<SearchResult> results(int generation, Collection<Integer> bookIds,
                                      SearchContext context) {
        if (bookIds.isEmpty()) {
            return List.of();
        }
        Set<Integer> keys = new HashSet<>(bookIds);
        Future<Map<Integer, GridBookMetadata>> future;
        try {
            future = pageExecutor().submit(() -> map(generation).getAll(keys));
        } catch (RejectedExecutionException saturated) {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Grid metadata reader is saturated");
        }
        try {
            Map<Integer, GridBookMetadata> found = future.get(Math.max(0, context.deadline(peerTimeout) - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (found.size() < keys.size()) {
                throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Incomplete grid metadata for search page");
            }
            List<SearchResult> results = new ArrayList<>(found.size());
            for (GridBookMetadata book : found.values()) {
                results.add(toSearchResult(book));
            }
            return results;
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Interrupted while reading grid metadata");
        } catch (TimeoutException timeout) {
            future.cancel(true);
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Grid metadata read timed out");
        } catch (ExecutionException failure) {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Grid metadata read failed");
        }
    }

    @Override
    public Optional<BookDetails> bookDetails(int generation, int bookId) {
        try {
            GridBookMetadata book = map(generation)
                    .getAsync(bookId)
                    .toCompletableFuture()
                    .get(peerTimeout.toNanos(), TimeUnit.NANOSECONDS);
            return Optional.ofNullable(book).map(GridMetadataReader::toBookDetails);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Interrupted while reading grid metadata");
        } catch (TimeoutException timeout) {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Grid metadata read timed out");
        } catch (ExecutionException | RuntimeException failure) {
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
        Future<Map<Integer, BookFilter>> future = refreshExecutor().submit(() -> loadFilters(generation, keys));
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

    @Override
    public void close() {
        ExecutorService refresh;
        ExecutorService page;
        synchronized (poolsLock) {
            refresh = refreshExecutor;
            page = pageExecutor;
            refreshExecutor = null;
            pageExecutor = null;
        }
        shutdownPool(refresh);
        shutdownPool(page);
        refreshInFlight.set(false);
    }

    boolean hasActivePools() {
        synchronized (poolsLock) {
            return (refreshExecutor != null && !refreshExecutor.isTerminated())
                    || (pageExecutor != null && !pageExecutor.isTerminated());
        }
    }

    private ExecutorService refreshExecutor() {
        synchronized (poolsLock) {
            if (refreshExecutor == null || refreshExecutor.isShutdown()) {
                refreshExecutor = singleThreadRefreshPool();
            }
            return refreshExecutor;
        }
    }

    private ExecutorService pageExecutor() {
        synchronized (poolsLock) {
            if (pageExecutor == null || pageExecutor.isShutdown()) {
                pageExecutor = boundedPagePool();
            }
            return pageExecutor;
        }
    }

    private void shutdownPool(ExecutorService pool) {
        if (pool == null) {
            return;
        }
        pool.shutdownNow();
        try {
            pool.awaitTermination(peerTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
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

    private static ExecutorService singleThreadRefreshPool() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1, 1, REFRESH_IDLE_SECONDS, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                Thread.ofPlatform().name(REFRESH_THREAD).daemon(true).factory());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    private static ExecutorService boundedPagePool() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                MAX_CONCURRENT_PAGE_READS, MAX_CONCURRENT_PAGE_READS, PAGE_IDLE_SECONDS, TimeUnit.SECONDS,
                new SynchronousQueue<>(),
                Thread.ofPlatform().name(PAGE_THREAD_PREFIX, 1).daemon(true).factory());
        pool.allowCoreThreadTimeOut(true);
        return pool;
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
