package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.cluster.Cluster;
import com.hazelcast.cluster.Member;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.core.IExecutorService;
import com.hazelcast.core.MemberLeftException;
import com.hazelcast.map.IMap;
import com.hazelcast.partition.Partition;
import com.hazelcast.partition.PartitionService;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.grid.MemberIdentity;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;
import org.ulpgc.tarantino.common.grid.TermPostingsResult;
import org.ulpgc.tarantino.common.grid.TermPostingsTask;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.TaskLog;
import org.ulpgc.tarantino.common.operations.TermPostingsCall;
import org.ulpgc.tarantino.query.model.PostingsFetch;
import org.ulpgc.tarantino.query.model.SearchContext;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GridPostingsReaderTaskLogTest {

    private static final WorkerIdentity CALLER = new WorkerIdentity("n1-w1", "n1");
    private static final WorkerIdentity OWNER_A = new WorkerIdentity("n2-w1", "n2");
    private static final WorkerIdentity OWNER_B = new WorkerIdentity("n3-w1", "n3");

    @Test
    void doesNotWriteTermPostingsCallWhenTraceIsDisabled() {
        CapturingTaskLog log = new CapturingTaskLog(CALLER);
        HazelcastInstance hz = fakeHazelcast(
                Map.of("love", OWNER_A),
                term -> CompletableFuture.completedFuture(buildResult(term, OWNER_A)));

        GridPostingsReader reader = new GridPostingsReader(() -> hz, Duration.ofSeconds(2), log);
        PostingsFetch fetch = reader.fetch(1, List.of("love"), List.of("b1"), SearchContext.untraced("req-1"));

        assertEquals(1, fetch.postings().size());
        assertEquals(List.of("n2-w1"), fetch.computedBy());
        assertTrue(log.calls.isEmpty());
    }

    @Test
    void writesExactlyOneOkCallPerTermWhenTraceIsEnabled() {
        CapturingTaskLog log = new CapturingTaskLog(CALLER);
        HazelcastInstance hz = fakeHazelcast(
                Map.of("love", OWNER_A, "whale", OWNER_B),
                term -> {
                    WorkerIdentity owner = "love".equals(term) ? OWNER_A : OWNER_B;
                    return CompletableFuture.completedFuture(buildResult(term, owner));
                });

        GridPostingsReader reader = new GridPostingsReader(() -> hz, Duration.ofSeconds(2), log);
        PostingsFetch fetch = reader.fetch(
                1, List.of("love", "whale"), List.of("b1"), new SearchContext("req-trace-1", true));

        assertEquals(2, fetch.postings().size());
        assertEquals(List.of("n2-w1", "n3-w1"), fetch.computedBy());
        assertEquals(2, log.calls.size());

        TermPostingsCall first = log.calls.get(0);
        assertEquals("req-trace-1", first.requestId());
        assertEquals("love", first.term());
        assertEquals(TermPostingsCall.Status.OK, first.status());
        assertEquals("n2-w1", first.targetOwner());
        assertEquals("n2-w1", first.owner());
        assertTrue(first.roundtripMicros() >= 0L);

        TermPostingsCall second = log.calls.get(1);
        assertEquals("req-trace-1", second.requestId());
        assertEquals("whale", second.term());
        assertEquals(TermPostingsCall.Status.OK, second.status());
        assertEquals("n3-w1", second.targetOwner());
        assertEquals("n3-w1", second.owner());
        assertTrue(second.roundtripMicros() >= 0L);
    }

    @Test
    void writesTimeoutStatusOncePerSubmittedTermAndFailsWithDependencyUnavailable() {
        CapturingTaskLog log = new CapturingTaskLog(CALLER);
        HazelcastInstance hz = fakeHazelcast(
                Map.of("love", OWNER_A, "whale", OWNER_B),
                term -> new Future<>() {
                    private volatile boolean cancelled;

                    @Override
                    public boolean cancel(boolean mayInterruptIfRunning) {
                        cancelled = true;
                        return true;
                    }

                    @Override
                    public boolean isCancelled() {
                        return cancelled;
                    }

                    @Override
                    public boolean isDone() {
                        return cancelled;
                    }

                    @Override
                    public TermPostingsResult get() throws ExecutionException {
                        throw new ExecutionException(new TimeoutException("timed out"));
                    }

                    @Override
                    public TermPostingsResult get(long timeout, TimeUnit unit) throws TimeoutException {
                        throw new TimeoutException("timed out");
                    }
                });

        GridPostingsReader reader = new GridPostingsReader(() -> hz, Duration.ofSeconds(1), log);
        ProblemException error = assertThrows(
                ProblemException.class,
                () -> reader.fetch(1, List.of("love", "whale"), List.of("b1"), new SearchContext("req-to", true)));

        assertEquals(ProblemCode.DEPENDENCY_UNAVAILABLE, error.code());
        assertEquals(2, log.calls.size());
        assertEquals(TermPostingsCall.Status.TIMEOUT, log.calls.get(0).status());
        assertEquals("love", log.calls.get(0).term());
        assertEquals("n2-w1", log.calls.get(0).targetOwner());
        assertNull(log.calls.get(0).owner());
        assertEquals(TermPostingsCall.Status.TIMEOUT, log.calls.get(1).status());
        assertEquals("whale", log.calls.get(1).term());
        assertNull(log.calls.get(1).owner());
    }

    @Test
    void writesOkThenMemberLeftThenErrorWithoutDoubleLogging() {
        CapturingTaskLog log = new CapturingTaskLog(CALLER);
        HazelcastInstance hz = fakeHazelcast(
                Map.of("love", OWNER_A, "whale", OWNER_B, "pride", CALLER),
                term -> switch (term) {
                    case "love" -> CompletableFuture.completedFuture(buildResult("love", OWNER_A));
                    case "whale" -> failedFuture(new MemberLeftException("member n3-w1 left"));
                    default -> new CompletableFuture<>();
                });

        GridPostingsReader reader = new GridPostingsReader(() -> hz, Duration.ofSeconds(2), log);
        ProblemException error = assertThrows(
                ProblemException.class,
                () -> reader.fetch(
                        1, List.of("love", "whale", "pride"), List.of("b1"), new SearchContext("req-ml", true)));

        assertEquals(ProblemCode.DEPENDENCY_UNAVAILABLE, error.code());
        assertEquals(3, log.calls.size());

        assertEquals("love", log.calls.get(0).term());
        assertEquals(TermPostingsCall.Status.OK, log.calls.get(0).status());
        assertEquals("n2-w1", log.calls.get(0).owner());

        assertEquals("whale", log.calls.get(1).term());
        assertEquals(TermPostingsCall.Status.MEMBER_LEFT, log.calls.get(1).status());
        assertEquals("n3-w1", log.calls.get(1).targetOwner());
        assertNull(log.calls.get(1).owner());

        assertEquals("pride", log.calls.get(2).term());
        assertEquals(TermPostingsCall.Status.ERROR, log.calls.get(2).status());
        assertEquals("n1-w1", log.calls.get(2).targetOwner());
        assertNull(log.calls.get(2).owner());
    }

    @Test
    void writesErrorWithNullTargetOwnerWhenPartitionOwnerIsUnknown() {
        CapturingTaskLog log = new CapturingTaskLog(CALLER);
        HazelcastInstance hz = fakeHazelcast(
                Map.of(),
                term -> failedFuture(new IllegalStateException("corrupt map")));

        GridPostingsReader reader = new GridPostingsReader(() -> hz, Duration.ofSeconds(2), log);
        ProblemException error = assertThrows(
                ProblemException.class,
                () -> reader.fetch(1, List.of("orphan"), List.of("b1"), new SearchContext("req-err", true)));

        assertEquals(ProblemCode.DEPENDENCY_UNAVAILABLE, error.code());
        assertEquals(1, log.calls.size());
        assertEquals("orphan", log.calls.getFirst().term());
        assertEquals(TermPostingsCall.Status.ERROR, log.calls.getFirst().status());
        assertNull(log.calls.getFirst().targetOwner());
        assertNull(log.calls.getFirst().owner());
    }

    private static TermPostingsResult buildResult(String term, WorkerIdentity owner) {
        Map<PostingKey, PostingSegment> mapData = Map.of(
                new PostingKey(term, "b1"), new PostingSegment(new int[]{11}, new int[]{2}));
        IMap<PostingKey, PostingSegment> imap = (IMap<PostingKey, PostingSegment>) Proxy.newProxyInstance(
                GridPostingsReaderTaskLogTest.class.getClassLoader(),
                new Class<?>[]{IMap.class},
                (proxy, method, args) -> {
                    if ("getAll".equals(method.getName())) {
                        return mapData;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        Member localMember = fakeMember(owner);
        Cluster cluster = (Cluster) Proxy.newProxyInstance(
                GridPostingsReaderTaskLogTest.class.getClassLoader(),
                new Class<?>[]{Cluster.class},
                (proxy, method, args) -> {
                    if ("getLocalMember".equals(method.getName())) {
                        return localMember;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        HazelcastInstance localHz = (HazelcastInstance) Proxy.newProxyInstance(
                GridPostingsReaderTaskLogTest.class.getClassLoader(),
                new Class<?>[]{HazelcastInstance.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMap" -> imap;
                    case "getCluster" -> cluster;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        TermPostingsTask task = new TermPostingsTask(1, term, List.of("b1"), "req", false);
        task.setHazelcastInstance(localHz);
        return task.call();
    }

    private static Future<TermPostingsResult> failedFuture(Throwable cause) {
        return new Future<>() {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                return false;
            }

            @Override
            public boolean isCancelled() {
                return false;
            }

            @Override
            public boolean isDone() {
                return true;
            }

            @Override
            public TermPostingsResult get() throws ExecutionException {
                throw new ExecutionException(cause);
            }

            @Override
            public TermPostingsResult get(long timeout, TimeUnit unit) throws ExecutionException {
                throw new ExecutionException(cause);
            }
        };
    }

    private static HazelcastInstance fakeHazelcast(
            Map<String, WorkerIdentity> ownersByTerm,
            Function<String, Future<TermPostingsResult>> taskFutures) {
        IExecutorService executor = (IExecutorService) Proxy.newProxyInstance(
                GridPostingsReaderTaskLogTest.class.getClassLoader(),
                new Class<?>[]{IExecutorService.class},
                (proxy, method, args) -> {
                    if ("submitToKeyOwner".equals(method.getName())) {
                        String term = (String) args[1];
                        return taskFutures.apply(term);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });

        PartitionService partitionService = (PartitionService) Proxy.newProxyInstance(
                GridPostingsReaderTaskLogTest.class.getClassLoader(),
                new Class<?>[]{PartitionService.class},
                (proxy, method, args) -> {
                    if ("getPartition".equals(method.getName())) {
                        String term = (String) args[0];
                        return fakePartition(ownersByTerm.get(term));
                    }
                    throw new UnsupportedOperationException(method.getName());
                });

        return (HazelcastInstance) Proxy.newProxyInstance(
                GridPostingsReaderTaskLogTest.class.getClassLoader(),
                new Class<?>[]{HazelcastInstance.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getExecutorService" -> executor;
                    case "getPartitionService" -> partitionService;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Partition fakePartition(WorkerIdentity owner) {
        Member member = owner == null ? null : fakeMember(owner);
        return (Partition) Proxy.newProxyInstance(
                GridPostingsReaderTaskLogTest.class.getClassLoader(),
                new Class<?>[]{Partition.class},
                (proxy, method, args) -> {
                    if ("getOwner".equals(method.getName())) {
                        return member;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Member fakeMember(WorkerIdentity owner) {
        return (Member) Proxy.newProxyInstance(
                GridPostingsReaderTaskLogTest.class.getClassLoader(),
                new Class<?>[]{Member.class},
                (proxy, method, args) -> {
                    if ("getAttribute".equals(method.getName())) {
                        String key = (String) args[0];
                        if (MemberIdentity.WORKER_ID.equals(key)) {
                            return owner.workerId();
                        }
                        if (MemberIdentity.NODE.equals(key)) {
                            return owner.node();
                        }
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static final class CapturingTaskLog extends TaskLog {

        private final List<TermPostingsCall> calls = new ArrayList<>();

        private CapturingTaskLog(WorkerIdentity identity) {
            super(identity);
        }

        @Override
        public void write(TermPostingsCall call) {
            calls.add(call);
        }
    }
}
