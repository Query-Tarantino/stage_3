package org.ulpgc.tarantino.bench.faultload;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenLoopLoadGeneratorTest {

    private static final Instant T0 = Instant.parse("2026-11-21T10:00:00.000Z");

    @Test
    void schedulesAtFixedRatePreservesScheduledVsActualTimesAndStopsAtDuration() {
        FaultLoadConfig config = FaultLoadConfig.dropOnSaturation(
                50.0,
                Optional.of(Duration.ofMillis(60)),
                Duration.ofSeconds(2),
                8);
        MutableClock clock = new MutableClock(T0);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        RecordingSink sink = new RecordingSink();
        AtomicInteger clientCalls = new AtomicInteger();

        FaultLoadClient client = (path, timeout) -> {
            clientCalls.incrementAndGet();
            clock.advance(Duration.ofMillis(5));
            return new FaultLoadClient.HttpReply(
                    200,
                    Optional.of("req-" + clientCalls.get()),
                    Optional.of("n1-w1"),
                    Optional.of("n1"),
                    Optional.of("g1-b1-abc"));
        };

        try (ExecutorService executor = Executors.newSingleThreadExecutor();
             OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                     config,
                     List.of("/documents/alpha", "/documents/beta"),
                     client,
                     sink,
                     clock,
                     scheduler,
                     executor)) {
            generator.start();
            assertEquals(Duration.ofMillis(20), scheduler.scheduledInterval());

            clock.set(T0.plusMillis(3));
            scheduler.fireTick();
            assertTrue(sink.awaitCount(1, Duration.ofSeconds(2)));

            clock.set(T0.plusMillis(24));
            scheduler.fireTick();
            assertTrue(sink.awaitCount(2, Duration.ofSeconds(2)));

            clock.set(T0.plusMillis(46));
            scheduler.fireTick();
            assertTrue(sink.awaitCount(3, Duration.ofSeconds(2)));

            clock.set(T0.plusMillis(60));
            scheduler.fireTick();
            assertTrue(generator.isStopping());

            OpenLoopLoadGenerator.RunSummary summary = generator.stop();
            assertEquals(3L, summary.scheduledCount());
            assertEquals(3L, summary.completedCount());
            assertEquals(3L, summary.accountedCount());
            assertEquals(3, clientCalls.get());
        }

        List<FaultLoadSample> samples = sink.sortedSamples();
        assertEquals(3, samples.size());
        assertEquals(T0, samples.get(0).scheduledAt());
        assertEquals(Optional.of(T0.plusMillis(3)), samples.get(0).startedAt());
        assertEquals(T0.plusMillis(8), samples.get(0).completedAt());
        assertEquals(Optional.of(Duration.ofMillis(3)), samples.get(0).schedulingLag());
        assertEquals(OptionalLong.of(5_000L), samples.get(0).latencyMicros());
        assertEquals("/documents/alpha", samples.get(0).path());

        assertEquals(T0.plusMillis(20), samples.get(1).scheduledAt());
        assertEquals(Optional.of(Duration.ofMillis(4)), samples.get(1).schedulingLag());
        assertEquals("/documents/beta", samples.get(1).path());

        assertEquals(T0.plusMillis(40), samples.get(2).scheduledAt());
        assertEquals(Optional.of(Duration.ofMillis(6)), samples.get(2).schedulingLag());
        assertEquals("/documents/alpha", samples.get(2).path());
        assertEquals(1, sink.closeCount());
    }

    @Test
    void slowRequestDoesNotBlockSchedulingAndConcurrentRequestsOverlap() throws Exception {
        FaultLoadConfig config = FaultLoadConfig.dropOnSaturation(
                50.0, Optional.empty(), Duration.ofSeconds(2), 4);
        MutableClock clock = new MutableClock(T0);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        RecordingSink sink = new RecordingSink();

        CountDownLatch slowStarted = new CountDownLatch(1);
        CountDownLatch releaseSlow = new CountDownLatch(1);
        CountDownLatch threeConcurrent = new CountDownLatch(3);
        CountDownLatch releaseFast = new CountDownLatch(1);
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger peakInFlight = new AtomicInteger();
        AtomicInteger callOrder = new AtomicInteger();

        FaultLoadClient client = (path, timeout) -> {
            int call = callOrder.incrementAndGet();
            int current = inFlight.incrementAndGet();
            peakInFlight.accumulateAndGet(current, Math::max);
            threeConcurrent.countDown();
            try {
                if (call == 1) {
                    slowStarted.countDown();
                    releaseSlow.await(5, TimeUnit.SECONDS);
                } else {
                    releaseFast.await(5, TimeUnit.SECONDS);
                }
                return new FaultLoadClient.HttpReply(
                        200,
                        Optional.of("req-" + call),
                        Optional.of("n1-w1"),
                        Optional.of("n1"),
                        Optional.empty());
            } finally {
                inFlight.decrementAndGet();
            }
        };

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
             OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                     config, List.of("/documents/love"), client, sink, clock, scheduler, executor)) {
            generator.start();

            scheduler.fireTick();
            assertTrue(slowStarted.await(2, TimeUnit.SECONDS));

            scheduler.fireTick();
            scheduler.fireTick();
            assertTrue(threeConcurrent.await(2, TimeUnit.SECONDS));
            assertEquals(3, peakInFlight.get());

            releaseFast.countDown();
            assertTrue(sink.awaitCount(2, Duration.ofSeconds(2)));
            assertEquals(1, generator.activeTaskCount());

            releaseSlow.countDown();
            OpenLoopLoadGenerator.RunSummary summary = generator.stop();
            assertEquals(3L, summary.scheduledCount());
            assertEquals(3L, summary.completedCount());
            assertEquals(0, generator.activeTaskCount());
        }
    }

    @Test
    void classifiesHttpErrorTimeoutAndConnectionErrorWithoutAutomaticRetries() {
        FaultLoadConfig config = FaultLoadConfig.dropOnSaturation(
                100.0, Optional.empty(), Duration.ofSeconds(2), 4);
        MutableClock clock = new MutableClock(T0);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        RecordingSink sink = new RecordingSink();
        AtomicInteger calls = new AtomicInteger();

        FaultLoadClient client = (path, timeout) -> {
            int attempt = calls.incrementAndGet();
            clock.advance(Duration.ofMillis(10));
            return switch (attempt) {
                case 1 -> new FaultLoadClient.HttpReply(503, Optional.of("req-503"), Optional.empty(), Optional.empty(), Optional.empty());
                case 2 -> new FaultLoadClient.TimedOut("request timed out");
                default -> new FaultLoadClient.ConnectionFailed("connection refused");
            };
        };

        try (ExecutorService executor = Executors.newSingleThreadExecutor();
             OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                     config, List.of("/documents/q"), client, sink, clock, scheduler, executor)) {
            generator.start();
            scheduler.fireTick();
            scheduler.fireTick();
            scheduler.fireTick();

            OpenLoopLoadGenerator.RunSummary summary = generator.stop();
            assertEquals(3, calls.get());
            assertEquals(3L, summary.scheduledCount());
            assertEquals(0L, summary.completedCount());
            assertEquals(1L, summary.httpErrorCount());
            assertEquals(1L, summary.timeoutCount());
            assertEquals(1L, summary.connectionErrorCount());
            assertEquals(0L, summary.saturatedCount());
            assertEquals(3L, summary.accountedCount());
        }

        List<FaultLoadSample> samples = sink.sortedSamples();
        assertEquals(FaultLoadSample.Outcome.HTTP_ERROR, samples.get(0).outcome());
        assertEquals(OptionalInt.of(503), samples.get(0).status());
        assertEquals(Optional.of("req-503"), samples.get(0).requestId());

        assertEquals(FaultLoadSample.Outcome.TIMEOUT, samples.get(1).outcome());
        assertTrue(samples.get(1).status().isEmpty());

        assertEquals(FaultLoadSample.Outcome.CONNECTION_ERROR, samples.get(2).outcome());
        assertTrue(samples.get(2).status().isEmpty());
    }

    @Test
    void appliesDropAndBoundedWaitSaturationPoliciesWithoutTurningSaturationIntoHttpError() throws Exception {
        FaultLoadConfig dropConfig = FaultLoadConfig.dropOnSaturation(
                50.0, Optional.empty(), Duration.ofSeconds(2), 2);
        MutableClock clock = new MutableClock(T0);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        RecordingSink dropSink = new RecordingSink();
        CountDownLatch twoInFlight = new CountDownLatch(2);
        CountDownLatch releaseInFlight = new CountDownLatch(1);
        AtomicInteger dropClientCalls = new AtomicInteger();

        FaultLoadClient blockingClient = (path, timeout) -> {
            dropClientCalls.incrementAndGet();
            twoInFlight.countDown();
            releaseInFlight.await(5, TimeUnit.SECONDS);
            return new FaultLoadClient.HttpReply(200, Optional.of("req"), Optional.empty(), Optional.empty(), Optional.empty());
        };

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
             OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                     dropConfig, List.of("/documents/a"), blockingClient, dropSink, clock, scheduler, executor)) {
            generator.start();
            scheduler.fireTick();
            scheduler.fireTick();
            assertTrue(twoInFlight.await(2, TimeUnit.SECONDS));

            scheduler.fireTick();
            scheduler.fireTick();
            assertTrue(dropSink.awaitCount(2, Duration.ofSeconds(2)));

            releaseInFlight.countDown();
            OpenLoopLoadGenerator.RunSummary summary = generator.stop();
            assertEquals(4L, summary.scheduledCount());
            assertEquals(2L, summary.completedCount());
            assertEquals(0L, summary.httpErrorCount());
            assertEquals(2L, summary.saturatedCount());
            assertEquals(2, dropClientCalls.get());
        }

        List<FaultLoadSample> saturated = dropSink.sortedSamples().stream()
                .filter(s -> s.outcome() == FaultLoadSample.Outcome.SATURATED)
                .toList();
        assertEquals(2, saturated.size());
        for (FaultLoadSample sample : saturated) {
            assertTrue(sample.status().isEmpty());
            assertTrue(sample.startedAt().isEmpty());
            assertTrue(sample.latencyMicros().isEmpty());
        }

        FaultLoadConfig waitConfig = FaultLoadConfig.boundedWaitOnSaturation(
                50.0, Optional.empty(), Duration.ofSeconds(2), 1, Duration.ofSeconds(2), 1);
        ManualTickScheduler waitScheduler = new ManualTickScheduler();
        RecordingSink waitSink = new RecordingSink();
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger waitCalls = new AtomicInteger();

        FaultLoadClient waitClient = (path, timeout) -> {
            int call = waitCalls.incrementAndGet();
            if (call == 1) {
                firstStarted.countDown();
                releaseFirst.await(5, TimeUnit.SECONDS);
            }
            return new FaultLoadClient.HttpReply(200, Optional.of("w-" + call), Optional.empty(), Optional.empty(), Optional.empty());
        };

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
             OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                     waitConfig, List.of("/documents/b"), waitClient, waitSink, clock, waitScheduler, executor)) {
            generator.start();
            waitScheduler.fireTick();
            assertTrue(firstStarted.await(2, TimeUnit.SECONDS));

            waitScheduler.fireTick();
            waitScheduler.fireTick();
            assertTrue(waitSink.awaitCount(1, Duration.ofSeconds(2)));

            releaseFirst.countDown();
            OpenLoopLoadGenerator.RunSummary summary = generator.stop();
            assertEquals(3L, summary.scheduledCount());
            assertEquals(2L, summary.completedCount());
            assertEquals(1L, summary.saturatedCount());
            assertEquals(2, waitCalls.get());
        }
    }

    @Test
    void cancelsInFlightRequestsCleanlyAndClosesResourcesIdempotentlyWithoutPostCloseWrites() throws Exception {
        FaultLoadConfig config = FaultLoadConfig.dropOnSaturation(
                50.0, Optional.empty(), Duration.ofSeconds(5), 2);
        MutableClock clock = new MutableClock(T0);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        RecordingSink sink = new RecordingSink();
        CountDownLatch started = new CountDownLatch(2);
        AtomicInteger clientClosed = new AtomicInteger();

        FaultLoadClient cancellableClient = new FaultLoadClient() {
            @Override
            public Response execute(String path, Duration timeout) throws InterruptedException {
                started.countDown();
                new CountDownLatch(1).await();
                return new HttpReply(200, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
            }

            @Override
            public void close() {
                clientClosed.incrementAndGet();
            }
        };

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                    config, List.of("/documents/hang"), cancellableClient, sink, clock, scheduler, executor);
            generator.start();
            scheduler.fireTick();
            scheduler.fireTick();
            assertTrue(started.await(2, TimeUnit.SECONDS));

            OpenLoopLoadGenerator.RunSummary cancelled = generator.cancel();
            assertEquals(2L, cancelled.scheduledCount());
            assertEquals(2L, cancelled.cancelledCount());
            assertEquals(2L, cancelled.accountedCount());
            assertEquals(0, generator.activeTaskCount());
            assertTrue(scheduler.handleCancelled());

            scheduler.fireTick();
            generator.close();
            generator.stop();

            assertEquals(1, sink.closeCount());
            assertEquals(1, clientClosed.get());
            assertEquals(0, sink.writesAfterClose());
            assertEquals(2, sink.sortedSamples().size());
        }
    }

    @Test
    void validatesConfigurationSampleAndGeneratorParameters() {
        assertThrows(IllegalArgumentException.class, () ->
                FaultLoadConfig.dropOnSaturation(0.0, Optional.empty(), Duration.ofSeconds(1), 1));
        assertThrows(IllegalArgumentException.class, () ->
                FaultLoadConfig.dropOnSaturation(Double.NaN, Optional.empty(), Duration.ofSeconds(1), 1));
        assertThrows(IllegalArgumentException.class, () ->
                FaultLoadConfig.dropOnSaturation(10.0, Optional.of(Duration.ZERO), Duration.ofSeconds(1), 1));
        assertThrows(IllegalArgumentException.class, () ->
                FaultLoadConfig.dropOnSaturation(10.0, Optional.empty(), Duration.ZERO, 1));
        assertThrows(IllegalArgumentException.class, () ->
                FaultLoadConfig.dropOnSaturation(10.0, Optional.empty(), Duration.ofSeconds(1), 0));
        assertThrows(IllegalArgumentException.class, () ->
                FaultLoadConfig.boundedWaitOnSaturation(10.0, Optional.empty(), Duration.ofSeconds(1), 1, Duration.ZERO, 1));
        assertThrows(IllegalArgumentException.class, () ->
                FaultLoadConfig.boundedWaitOnSaturation(10.0, Optional.empty(), Duration.ofSeconds(1), 1, Duration.ofMillis(10), 0));

        assertEquals("/documents/pride+prejudice", FaultLoadSample.documentsPath("  pride   prejudice "));
        assertThrows(IllegalArgumentException.class, () -> FaultLoadSample.documentsPath("   "));
        assertThrows(IllegalArgumentException.class, () -> new FaultLoadSample(
                1L, "/documents/a", T0, Optional.of(T0), T0, OptionalInt.of(503), OptionalLong.of(10),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                FaultLoadSample.Outcome.COMPLETED));
        assertThrows(IllegalArgumentException.class, () -> new FaultLoadSample(
                1L, "/documents/a", T0, Optional.empty(), T0, OptionalInt.of(503), OptionalLong.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                FaultLoadSample.Outcome.SATURATED));

        FaultLoadClient noopClient = (path, timeout) -> new FaultLoadClient.TimedOut("none");
        assertThrows(IllegalArgumentException.class, () -> new OpenLoopLoadGenerator(
                FaultLoadConfig.defaults(), List.of(), noopClient, sample -> { }, Clock.systemUTC()));
        assertThrows(IllegalArgumentException.class, () -> new OpenLoopLoadGenerator(
                FaultLoadConfig.defaults(), List.of("relative/path"), noopClient, sample -> { }, Clock.systemUTC()));
    }

    private static final class ManualTickScheduler implements OpenLoopLoadGenerator.TickScheduler {

        private volatile Runnable tickAction;
        private volatile Duration interval;
        private volatile boolean handleCancelled;

        @Override
        public AutoCloseable scheduleAtFixedRate(Runnable tickAction, Duration interval) {
            this.tickAction = tickAction;
            this.interval = interval;
            return () -> this.handleCancelled = true;
        }

        @Override
        public void shutdownNow() {
            this.handleCancelled = true;
        }

        void fireTick() {
            if (tickAction != null) {
                tickAction.run();
            }
        }

        Duration scheduledInterval() {
            return interval;
        }

        boolean handleCancelled() {
            return handleCancelled;
        }
    }

    private static final class RecordingSink implements FaultLoadSampleSink {

        private final List<FaultLoadSample> samples = new CopyOnWriteArrayList<>();
        private final Object monitor = new Object();
        private final AtomicInteger closes = new AtomicInteger();
        private final AtomicInteger postCloseWrites = new AtomicInteger();
        private volatile boolean closed = false;

        @Override
        public void onSample(FaultLoadSample sample) {
            if (closed) {
                postCloseWrites.incrementAndGet();
                return;
            }
            samples.add(sample);
            synchronized (monitor) {
                monitor.notifyAll();
            }
        }

        @Override
        public void close() {
            closed = true;
            closes.incrementAndGet();
        }

        boolean awaitCount(int expected, Duration timeout) {
            long deadline = System.nanoTime() + timeout.toNanos();
            synchronized (monitor) {
                while (samples.size() < expected) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0L) {
                        return false;
                    }
                    try {
                        monitor.wait(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
                return true;
            }
        }

        List<FaultLoadSample> sortedSamples() {
            List<FaultLoadSample> copy = new ArrayList<>(samples);
            copy.sort(Comparator.comparingLong(FaultLoadSample::sequenceNumber));
            return copy;
        }

        int closeCount() {
            return closes.get();
        }

        int writesAfterClose() {
            return postCloseWrites.get();
        }
    }

    private static final class MutableClock extends Clock {

        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void set(Instant instant) {
            current.set(instant);
        }

        void advance(Duration delta) {
            current.updateAndGet(now -> now.plus(delta));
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
            return current.get();
        }
    }
}
