package org.ulpgc.tarantino.bench.trial;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadyWaitTest {

    private static final String VERSION = "g1-b12-3f2a9c1e";
    private static final String OLDER_VERSION = "g1-b11-77aa01c2";
    private static final TrialWorker FIRST = worker("n1-w1", true);
    private static final TrialWorker SECOND = worker("n2-w1", true);
    private static final TrialWorker WITHOUT_QUERY = worker("n3-w1", false);
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final MovingClock clock = new MovingClock();

    @Test
    void isReadyAtOnceWhenEveryQueryWorkerServesTheVersionAndTheClusterIsSafe() {
        FakeCluster cluster = new FakeCluster(List.of(FIRST, SECOND, WITHOUT_QUERY));

        assertTrue(new ReadyWait(cluster, clock, clock::sleep).readyWithin(TIMEOUT));
        assertEquals(Duration.ZERO, clock.slept);
    }

    @Test
    void waitsForAnInstanceThatStillServesAnOlderVersion() {
        FakeCluster cluster = new FakeCluster(List.of(FIRST, SECOND));
        cluster.versions.put(SECOND.workerId(), new ArrayDeque<>(List.of(OLDER_VERSION, OLDER_VERSION)));

        assertEquals(Optional.of("[n2-w1] are not ready on " + VERSION), new ReadyWait(cluster, clock, clock::sleep).unmet());
        assertTrue(new ReadyWait(cluster, clock, clock::sleep).readyWithin(TIMEOUT));
        assertEquals(ReadyWait.POLL, clock.slept);
    }

    @Test
    void asksEveryWorkerWhetherTheClusterIsSafeButOnlyQueryWorkersWhetherTheyAreReady() {
        FakeCluster cluster = new FakeCluster(List.of(FIRST, WITHOUT_QUERY));
        cluster.unsafe.add(WITHOUT_QUERY.workerId());

        assertEquals(Optional.of("[n3-w1] do not report a safe cluster"), new ReadyWait(cluster, clock, clock::sleep).unmet());
    }

    @Test
    void isNotReadyWithoutAnyWorkerOfTheRoleQuery() {
        FakeCluster cluster = new FakeCluster(List.of(WITHOUT_QUERY));

        assertEquals(Optional.of("control lists no alive worker with the role query"),
                new ReadyWait(cluster, clock, clock::sleep).unmet());
    }

    @Test
    void givesUpOnceTheTimeoutHasPassed() {
        FakeCluster cluster = new FakeCluster(List.of(FIRST));
        cluster.unsafe.add(FIRST.workerId());

        assertFalse(new ReadyWait(cluster, clock, clock::sleep).readyWithin(TIMEOUT));
        assertTrue(clock.slept.compareTo(TIMEOUT) < 0);
        assertTrue(clock.slept.plus(ReadyWait.POLL).plus(ReadyWait.POLL).compareTo(TIMEOUT) >= 0);
    }

    @Test
    void exitsOneWhenNotReadyAndZeroWhenReady() {
        FakeCluster unsafe = new FakeCluster(List.of(FIRST));
        unsafe.unsafe.add(FIRST.workerId());

        assertEquals(ReadyTool.NOT_READY, ReadyTool.run(unsafe, TIMEOUT, clock, clock::sleep));
        assertEquals(ReadyTool.READY, ReadyTool.run(new FakeCluster(List.of(FIRST)), TIMEOUT, clock, clock::sleep));
    }

    private static TrialWorker worker(String workerId, boolean query) {
        return new TrialWorker(workerId, query, URI.create("http://" + workerId + ":7000"));
    }

    private static final class FakeCluster implements ReadyCluster {

        private final List<TrialWorker> workers;
        private final Map<String, Deque<String>> versions = new HashMap<>();
        private final Set<String> unsafe = new HashSet<>();

        private FakeCluster(List<TrialWorker> workers) {
            this.workers = workers;
        }

        @Override
        public Optional<String> indexVersion() {
            return Optional.of(VERSION);
        }

        @Override
        public List<TrialWorker> workers() {
            return workers;
        }

        @Override
        public Optional<String> readyOn(TrialWorker worker) {
            Deque<String> answers = versions.getOrDefault(worker.workerId(), new ArrayDeque<>());
            return Optional.of(answers.isEmpty() ? VERSION : answers.poll());
        }

        @Override
        public boolean clusterSafe(TrialWorker worker) {
            return !unsafe.contains(worker.workerId());
        }
    }

    private static final class MovingClock extends Clock {

        private Instant now = Instant.parse("2026-12-09T10:00:00Z");
        private Duration slept = Duration.ZERO;

        void sleep(Duration duration) {
            now = now.plus(duration);
            slept = slept.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
