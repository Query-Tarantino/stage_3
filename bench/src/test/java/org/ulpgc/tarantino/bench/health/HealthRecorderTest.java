package org.ulpgc.tarantino.bench.health;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.bench.health.ConsulHealthClient.ConsulQueryException;
import org.ulpgc.tarantino.bench.health.HealthRecorder.PollOutcome;
import org.ulpgc.tarantino.bench.health.HealthSampleSink.HealthPollError;
import org.ulpgc.tarantino.bench.health.HealthSampleSink.HealthSnapshot;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HealthRecorderTest {

    @Test
    void recordsValidSingleMultiInstanceConsecutiveTransitionsAndEmptySnapshots() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-07T22:50:00Z"));
        AtomicInteger call = new AtomicInteger();
        ConsulHealthClient scripted = service -> switch (call.incrementAndGet()) {
            case 1 -> List.of(
                    instance("n3-w1", "n3", HealthStatus.PASSING),
                    instance("n1-w1", "n1", HealthStatus.PASSING));
            case 2 -> List.of(
                    instance("n1-w1", "n1", HealthStatus.PASSING),
                    instance("n3-w1", "n3", HealthStatus.CRITICAL));
            case 3 -> List.of(
                    instance("n1-w1", "n1", HealthStatus.PASSING),
                    instance("n3-w1", "n3", HealthStatus.PASSING));
            default -> List.of();
        };
        RecordingSink sink = new RecordingSink();

        try (HealthRecorder recorder = new HealthRecorder(
                scripted, ConsulHealthClient.DEFAULT_SERVICE, sink, clock, HealthRecorder.DEFAULT_INTERVAL, Duration.ofSeconds(2))) {
            assertEquals(PollOutcome.RECORDED, recorder.pollOnce());
            clock.advance(Duration.ofMillis(200));
            assertEquals(PollOutcome.RECORDED, recorder.pollOnce());
            clock.advance(Duration.ofMillis(200));
            assertEquals(PollOutcome.RECORDED, recorder.pollOnce());
            clock.advance(Duration.ofMillis(200));
            assertEquals(PollOutcome.RECORDED, recorder.pollOnce());
        }

        assertEquals(4, sink.snapshots.size());
        assertTrue(sink.errors.isEmpty());
        assertEquals(1, sink.closeCount.get());

        assertEquals(List.of("n1-w1", "n3-w1"),
                sink.snapshots.get(0).instances().stream().map(ServiceHealth::workerId).toList());
        assertEquals(HealthStatus.PASSING, sink.snapshots.get(0).instances().get(1).aggregateStatus());
        assertEquals(HealthStatus.CRITICAL, sink.snapshots.get(1).instances().get(1).aggregateStatus());
        assertEquals(HealthStatus.PASSING, sink.snapshots.get(2).instances().get(1).aggregateStatus());
        assertTrue(sink.snapshots.get(3).instances().isEmpty());
        assertEquals(Instant.parse("2026-12-07T22:50:00.200Z"), sink.snapshots.get(1).instant());
    }

    @Test
    void survivesTransientConsulErrorBetweenValidPollsAndDistinguishesErrorFromEmpty() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-07T22:51:00Z"));
        AtomicInteger call = new AtomicInteger();
        ConsulHealthClient flaky = service -> {
            int attempt = call.incrementAndGet();
            if (attempt == 2) {
                throw new ConsulQueryException(ConsulQueryException.Kind.HTTP_ERROR, 503, "no leader");
            }
            return List.of(instance("n1-w1", "n1", HealthStatus.PASSING));
        };
        RecordingSink sink = new RecordingSink();

        try (HealthRecorder recorder = new HealthRecorder(
                flaky, ConsulHealthClient.DEFAULT_SERVICE, sink, clock, HealthRecorder.DEFAULT_INTERVAL, Duration.ofSeconds(2))) {
            assertEquals(PollOutcome.RECORDED, recorder.pollOnce());
            clock.advance(Duration.ofMillis(200));
            assertEquals(PollOutcome.ERROR, recorder.pollOnce());
            clock.advance(Duration.ofMillis(200));
            assertEquals(PollOutcome.RECORDED, recorder.pollOnce());
        }

        assertEquals(2, sink.snapshots.size());
        assertEquals(1, sink.errors.size());
        assertEquals(ConsulQueryException.Kind.HTTP_ERROR, sink.errors.getFirst().kind());
        assertEquals(503, sink.errors.getFirst().httpStatus());
    }

    @Test
    void preventsConcurrentPollExecutionWithSingleFlightGuard() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger fetchCalls = new AtomicInteger();
        ConsulHealthClient gated = service -> {
            fetchCalls.incrementAndGet();
            entered.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return List.of(instance("n1-w1", "n1", HealthStatus.PASSING));
        };
        RecordingSink sink = new RecordingSink();

        try (HealthRecorder recorder = new HealthRecorder(
                gated, ConsulHealthClient.DEFAULT_SERVICE, sink, Clock.systemUTC(),
                HealthRecorder.DEFAULT_INTERVAL, Duration.ofSeconds(2));
             ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<PollOutcome> first = pool.submit(recorder::pollOnce);
            assertTrue(entered.await(5, TimeUnit.SECONDS));

            assertEquals(PollOutcome.SKIPPED_IN_FLIGHT, recorder.pollOnce());
            assertEquals(1, fetchCalls.get());

            release.countDown();
            assertEquals(PollOutcome.RECORDED, first.get(5, TimeUnit.SECONDS));
        }

        assertEquals(1, sink.snapshots.size());
    }

    @Test
    void slowScheduledPollDoesNotOverlapOrAccumulateBacklogAndWaitsForActivePollOnClose() throws Exception {
        CountDownLatch enteredFirst = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger concurrentNow = new AtomicInteger();
        AtomicInteger maxConcurrent = new AtomicInteger();
        AtomicInteger totalCalls = new AtomicInteger();

        ConsulHealthClient slow = service -> {
            int active = concurrentNow.incrementAndGet();
            maxConcurrent.accumulateAndGet(active, Math::max);
            try {
                int n = totalCalls.incrementAndGet();
                if (n == 1) {
                    enteredFirst.countDown();
                    assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                }
                return List.of(instance("n1-w1", "n1", HealthStatus.PASSING));
            } finally {
                concurrentNow.decrementAndGet();
            }
        };
        RecordingSink sink = new RecordingSink();
        HealthRecorder recorder = new HealthRecorder(
                slow, ConsulHealthClient.DEFAULT_SERVICE, sink, Clock.systemUTC(),
                Duration.ofMillis(10), Duration.ofSeconds(5));

        recorder.start();
        assertTrue(enteredFirst.await(5, TimeUnit.SECONDS));

        try (ExecutorService closer = Executors.newSingleThreadExecutor()) {
            Future<?> closeFuture = closer.submit(() -> {
                try {
                    recorder.close();
                } catch (Exception failure) {
                    throw new RuntimeException(failure);
                }
            });
            releaseFirst.countDown();
            closeFuture.get(5, TimeUnit.SECONDS);
        }

        assertEquals(1, maxConcurrent.get());
        assertEquals(1, totalCalls.get());
        assertEquals(1, sink.snapshots.size());
        assertEquals(0, sink.writesAfterClose.get());
        assertEquals(1, sink.closeCount.get());

        recorder.close();
        assertEquals(1, sink.closeCount.get());
        assertEquals(PollOutcome.STOPPED, recorder.pollOnce());
    }

    @Test
    void closesCleanlyWhenStoppedWhileIdle() throws Exception {
        RecordingSink sink = new RecordingSink();
        HealthRecorder recorder = new HealthRecorder(
                service -> List.of(), ConsulHealthClient.DEFAULT_SERVICE, sink, Clock.systemUTC(),
                HealthRecorder.DEFAULT_INTERVAL, Duration.ofSeconds(1));

        recorder.close();
        recorder.close();

        assertEquals(1, sink.closeCount.get());
        assertEquals(PollOutcome.STOPPED, recorder.pollOnce());
    }

    @Test
    void survivesSinkExceptionsClientRuntimeErrorsAndNullClientResultWithoutStoppingScheduler() throws Exception {
        AtomicInteger fetchCall = new AtomicInteger();
        CountDownLatch fourthCompleted = new CountDownLatch(1);
        ConsulHealthClient scripted = service -> switch (fetchCall.incrementAndGet()) {
            case 1 -> List.of(instance("n1-w1", "n1", HealthStatus.PASSING));
            case 2 -> throw new IllegalStateException("unexpected client runtime error");
            case 3 -> null;
            default -> {
                fourthCompleted.countDown();
                yield List.of(instance("n2-w1", "n2", HealthStatus.PASSING));
            }
        };

        AtomicInteger snapshotCalls = new AtomicInteger();
        AtomicInteger errorCalls = new AtomicInteger();
        HealthSampleSink flakySink = new HealthSampleSink() {
            @Override
            public void onSnapshot(HealthSnapshot snapshot) throws IOException {
                int call = snapshotCalls.incrementAndGet();
                if (call == 1) {
                    throw new IOException("transient disk write error");
                }
                if (call == 2) {
                    throw new IllegalStateException("transient runtime sink error");
                }
            }

            @Override
            public void onError(HealthPollError error) {
                errorCalls.incrementAndGet();
                throw new IllegalStateException("sink error handler failure");
            }
        };

        try (HealthRecorder recorder = new HealthRecorder(
                scripted, ConsulHealthClient.DEFAULT_SERVICE, flakySink, Clock.systemUTC(),
                Duration.ofNanos(500_000L), Duration.ofSeconds(2))) {
            recorder.start();
            recorder.start();
            assertTrue(fourthCompleted.await(5, TimeUnit.SECONDS));
        }

        assertTrue(snapshotCalls.get() >= 2);
        assertEquals(2, errorCalls.get());
    }

    @Test
    void interruptsHungPollOnCloseTerminatesPollingThreadAndRejectsRestart() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        AtomicReference<Thread> pollThread = new AtomicReference<>();

        ConsulHealthClient hungClient = service -> {
            pollThread.set(Thread.currentThread());
            entered.countDown();
            try {
                new CountDownLatch(1).await();
                return List.of();
            } catch (InterruptedException e) {
                interrupted.countDown();
                throw e;
            }
        };
        RecordingSink sink = new RecordingSink();
        HealthRecorder recorder = new HealthRecorder(
                hungClient, ConsulHealthClient.DEFAULT_SERVICE, sink, Clock.systemUTC(),
                Duration.ofMillis(10), Duration.ofMillis(50));

        recorder.start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));

        recorder.close();

        assertTrue(interrupted.await(5, TimeUnit.SECONDS));
        Thread thread = pollThread.get();
        thread.join(2_000L);
        assertFalse(thread.isAlive());
        assertEquals(1, sink.closeCount.get());
        assertEquals(0, sink.writesAfterClose.get());
        assertThrows(IllegalStateException.class, recorder::start);
    }

    @Test
    void recordsInvalidResponseErrorWhenClientReturnsNull() throws Exception {
        RecordingSink sink = new RecordingSink();
        try (HealthRecorder recorder = new HealthRecorder(
                service -> null, ConsulHealthClient.DEFAULT_SERVICE, sink, Clock.systemUTC(),
                HealthRecorder.DEFAULT_INTERVAL, Duration.ofSeconds(1))) {
            assertEquals(PollOutcome.ERROR, recorder.pollOnce());
        }

        assertEquals(0, sink.snapshots.size());
        assertEquals(1, sink.errors.size());
        assertEquals(ConsulQueryException.Kind.INVALID_RESPONSE, sink.errors.getFirst().kind());
    }

    private static ServiceHealth instance(String workerId, String node, HealthStatus status) {
        String serviceId = workerId + "-query";
        ConsulCheck check = new ConsulCheck("service:" + serviceId, serviceId, status.value(), status, "");
        return new ServiceHealth(
                workerId, node, "local", "10.0.0.11", 7000, serviceId,
                status, status, HealthStatus.PASSING, List.of(check));
    }

    private static final class RecordingSink implements HealthSampleSink {

        private final List<HealthSnapshot> snapshots = new CopyOnWriteArrayList<>();
        private final List<HealthPollError> errors = new CopyOnWriteArrayList<>();
        private final AtomicInteger closeCount = new AtomicInteger();
        private final AtomicInteger writesAfterClose = new AtomicInteger();

        @Override
        public void onSnapshot(HealthSnapshot snapshot) {
            if (closeCount.get() > 0) {
                writesAfterClose.incrementAndGet();
            }
            snapshots.add(snapshot);
        }

        @Override
        public void onError(HealthPollError error) {
            if (closeCount.get() > 0) {
                writesAfterClose.incrementAndGet();
            }
            errors.add(error);
        }

        @Override
        public void close() {
            closeCount.incrementAndGet();
        }
    }

    private static final class MutableClock extends Clock {

        private Instant current;

        private MutableClock(Instant start) {
            this.current = start;
        }

        void advance(Duration delta) {
            current = current.plus(delta);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
