package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.cluster.Member;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.core.HazelcastInstanceNotActiveException;
import com.hazelcast.core.IExecutorService;
import com.hazelcast.core.MemberLeftException;
import com.hazelcast.partition.Partition;
import com.hazelcast.partition.PartitionService;
import com.hazelcast.spi.exception.TargetNotMemberException;
import com.hazelcast.spi.exception.TargetDisconnectedException;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.MemberIdentity;
import org.ulpgc.tarantino.common.grid.TermPostingsResult;
import org.ulpgc.tarantino.common.grid.TermPostingsTask;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.common.operations.TaskLog;
import org.ulpgc.tarantino.common.operations.TermPostingsCall;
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
 * (SPEC §4.2, §4.8, §6.3 and §11.3). All task waits share one monotonic deadline of
 * {@code TARANTINO_PEER_TIMEOUT_SECONDS}; any failure or timeout fails the search with
 * {@code 503 DEPENDENCY_UNAVAILABLE} without partial results. When {@link SearchContext#trace()} is enabled and a
 * {@link TaskLog} is provided, writes exactly one {@link TermPostingsCall} per submitted task. Executed workers are
 * returned distinct and sorted ascending from {@link TermPostingsResult#ranOn()}.
 */
public class GridPostingsReader implements PostingsReader {

    private final Supplier<HazelcastInstance> hazelcast;
    private final Duration peerTimeout;
    private final TaskLog taskLog;

    public GridPostingsReader(Supplier<HazelcastInstance> hazelcast, Duration peerTimeout) {
        this(hazelcast, peerTimeout, null);
    }

    public GridPostingsReader(Supplier<HazelcastInstance> hazelcast, Duration peerTimeout, TaskLog taskLog) {
        this.hazelcast = hazelcast;
        this.peerTimeout = peerTimeout;
        this.taskLog = taskLog;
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
        List<SubmittedTask> submitted = new ArrayList<>(terms.size());
        int awaitedIndex = 0;
        String currentTerm = null;
        String currentTargetOwner = null;
        long currentStartedNanos = 0L;
        try {
            HazelcastInstance instance = hazelcast.get();
            IExecutorService executor = instance.getExecutorService(GridContracts.EXECUTOR);
            for (String term : terms) {
                currentTerm = term;
                currentTargetOwner = targetOwnerOf(instance, term);
                currentStartedNanos = System.nanoTime();
                TermPostingsTask task = new TermPostingsTask(
                        generation, term, batchList, context.requestId(), context.trace());
                Future<TermPostingsResult> future = executor.submitToKeyOwner(task, term);
                submitted.add(new SubmittedTask(term, currentTargetOwner, currentStartedNanos, future));
            }
            currentTerm = null;

            List<TermPostings> results = new ArrayList<>(submitted.size());
            Set<String> workers = new TreeSet<>();
            for (; awaitedIndex < submitted.size(); awaitedIndex++) {
                SubmittedTask entry = submitted.get(awaitedIndex);
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0L) {
                    throw new TimeoutException("grid postings deadline expired");
                }
                TermPostingsResult result = entry.future().get(remainingNanos, TimeUnit.NANOSECONDS);
                logCall(context, entry.term(), TermPostingsCall.Status.OK, entry.targetOwner(),
                        result.ranOn().workerId(), elapsedMicros(entry.startedNanos()));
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
            logFailedAndRemaining(context, submitted, awaitedIndex, currentTerm, currentTargetOwner,
                    currentStartedNanos, TermPostingsCall.Status.ERROR, TermPostingsCall.Status.ERROR);
            cancelAll(submitted);
            Thread.currentThread().interrupt();
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Interrupted while reading grid postings");
        } catch (TimeoutException timeout) {
            logFailedAndRemaining(context, submitted, awaitedIndex, currentTerm, currentTargetOwner,
                    currentStartedNanos, TermPostingsCall.Status.TIMEOUT, TermPostingsCall.Status.TIMEOUT);
            cancelAll(submitted);
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Grid postings task timed out");
        } catch (ExecutionException | RuntimeException failure) {
            TermPostingsCall.Status status = classifyFailure(failure);
            logFailedAndRemaining(context, submitted, awaitedIndex, currentTerm, currentTargetOwner,
                    currentStartedNanos, status, TermPostingsCall.Status.ERROR);
            cancelAll(submitted);
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Grid postings task failed");
        }
    }

    private void logFailedAndRemaining(
            SearchContext context,
            List<SubmittedTask> submitted,
            int awaitedIndex,
            String unsubmittedTerm,
            String unsubmittedTargetOwner,
            long unsubmittedStartedNanos,
            TermPostingsCall.Status primaryStatus,
            TermPostingsCall.Status siblingStatus) {
        if (!context.trace() || taskLog == null) {
            return;
        }
        if (unsubmittedTerm != null) {
            logCall(context, unsubmittedTerm, primaryStatus, unsubmittedTargetOwner,
                    null, elapsedMicros(unsubmittedStartedNanos));
            for (int i = awaitedIndex; i < submitted.size(); i++) {
                SubmittedTask entry = submitted.get(i);
                logCall(context, entry.term(), siblingStatus, entry.targetOwner(),
                        null, elapsedMicros(entry.startedNanos()));
            }
            return;
        }
        for (int i = awaitedIndex; i < submitted.size(); i++) {
            SubmittedTask entry = submitted.get(i);
            TermPostingsCall.Status status = (i == awaitedIndex) ? primaryStatus : siblingStatus;
            logCall(context, entry.term(), status, entry.targetOwner(),
                    null, elapsedMicros(entry.startedNanos()));
        }
    }

    private void logCall(
            SearchContext context,
            String term,
            TermPostingsCall.Status status,
            String targetOwner,
            String owner,
            long roundtripMicros) {
        if (context.trace() && taskLog != null) {
            taskLog.write(new TermPostingsCall(
                    context.requestId(), term, status, targetOwner, owner, roundtripMicros));
        }
    }

    private static TermPostingsCall.Status classifyFailure(Throwable failure) {
        Throwable cursor = failure;
        while (cursor != null) {
            if (cursor instanceof TimeoutException) {
                return TermPostingsCall.Status.TIMEOUT;
            }
            if (cursor instanceof MemberLeftException
                    || cursor instanceof TargetNotMemberException
                    || cursor instanceof TargetDisconnectedException
                    || cursor instanceof HazelcastInstanceNotActiveException) {
                return TermPostingsCall.Status.MEMBER_LEFT;
            }
            cursor = cursor.getCause();
        }
        return TermPostingsCall.Status.ERROR;
    }

    private static String targetOwnerOf(HazelcastInstance instance, String term) {
        try {
            PartitionService partitionService = instance.getPartitionService();
            Partition partition = partitionService == null ? null : partitionService.getPartition(term);
            Member owner = partition == null ? null : partition.getOwner();
            return owner == null ? null : MemberIdentity.of(owner).workerId();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static long elapsedMicros(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMicros(Math.max(0L, System.nanoTime() - startedNanos));
    }

    private static void cancelAll(List<SubmittedTask> submitted) {
        for (SubmittedTask entry : submitted) {
            if (!entry.future().isDone()) {
                entry.future().cancel(true);
            }
        }
    }

    private record SubmittedTask(
            String term,
            String targetOwner,
            long startedNanos,
            Future<TermPostingsResult> future) {
    }
}
