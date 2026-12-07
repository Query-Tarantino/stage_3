package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.core.IExecutorService;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.TermPostingsResult;
import org.ulpgc.tarantino.common.grid.TermPostingsTask;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.query.model.PostingsFetch;
import org.ulpgc.tarantino.query.model.SearchContext;
import org.ulpgc.tarantino.query.model.TermPostings;
import org.ulpgc.tarantino.query.ports.PostingsReader;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Reads postings in design {@code grid} by submitting one {@link TermPostingsTask} per term to its partition owner
 * (SPEC §4.2, §6.3 and §11.3). All task waits share one monotonic deadline of {@code TARANTINO_PEER_TIMEOUT_SECONDS};
 * any failure or timeout fails the search with {@code 503 DEPENDENCY_UNAVAILABLE} without partial results. Executed
 * workers are returned distinct and sorted ascending from {@link TermPostingsResult#ranOn()}.
 */
public class GridPostingsReader implements PostingsReader {

    private final Supplier<HazelcastInstance> hazelcast;
    private final Duration peerTimeout;

    public GridPostingsReader(Supplier<HazelcastInstance> hazelcast, Duration peerTimeout) {
        this.hazelcast = hazelcast;
        this.peerTimeout = peerTimeout;
    }

    @Override
    public List<TermPostings> postings(int generation, Collection<String> terms, Collection<String> batchIds) {
        return fetch(generation, terms, batchIds, SearchContext.untraced("-")).postings();
    }

    @Override
    public PostingsFetch fetch(
            int generation,
            Collection<String> terms,
            Collection<String> batchIds,
            SearchContext context) {
        if (terms.isEmpty() || batchIds.isEmpty()) {
            return new PostingsFetch(List.of(), List.of());
        }
        List<String> batchList = List.copyOf(batchIds);
        long deadlineNanos = System.nanoTime() + peerTimeout.toNanos();
        List<Future<TermPostingsResult>> futures = new ArrayList<>(terms.size());
        try {
            IExecutorService executor = hazelcast.get().getExecutorService(GridContracts.EXECUTOR);
            for (String term : terms) {
                TermPostingsTask task = new TermPostingsTask(
                        generation, term, batchList, context.requestId(), context.trace());
                futures.add(executor.submitToKeyOwner(task, term));
            }
            List<TermPostings> results = new ArrayList<>(futures.size());
            Set<String> workers = new TreeSet<>();
            for (Future<TermPostingsResult> future : futures) {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0L) {
                    throw new TimeoutException("grid postings deadline expired");
                }
                TermPostingsResult result = future.get(remainingNanos, TimeUnit.NANOSECONDS);
                workers.add(result.ranOn().workerId());
                if (result.bookIds().length > 0) {
                    results.add(new TermPostings(
                            result.term(),
                            Arrays.stream(result.bookIds()).boxed().toList(),
                            Arrays.stream(result.tfs()).boxed().toList()));
                }
            }
            return new PostingsFetch(results, List.copyOf(workers));
        } catch (InterruptedException interrupted) {
            cancelAll(futures);
            Thread.currentThread().interrupt();
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Interrupted while reading grid postings");
        } catch (TimeoutException timeout) {
            cancelAll(futures);
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Grid postings task timed out");
        } catch (ExecutionException | RuntimeException failure) {
            cancelAll(futures);
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Grid postings task failed");
        }
    }

    private static void cancelAll(List<Future<TermPostingsResult>> futures) {
        for (Future<TermPostingsResult> future : futures) {
            if (!future.isDone()) {
                future.cancel(true);
            }
        }
    }
}
