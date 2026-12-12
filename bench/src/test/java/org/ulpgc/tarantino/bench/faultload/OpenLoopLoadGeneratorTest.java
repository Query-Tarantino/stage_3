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

    private static final Duration SETTLE_POLL = Duration.ofMillis(5);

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
            assertTrue(activeTasksSettleAt(generator, 1, Duration.ofSeconds(2)));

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

    @Test
    void interleavesFourToOneProbesIndependentlyOfLatencyAndSeparatesFailuresFromIncorrectAnswers() throws Exception {
        ProbeCatalog catalog = ProbeCatalog.of(List.of(
                new ExpectedProbe("whale", 2, List.of(1, 2)),
                new ExpectedProbe("zephyr", 1, List.of(9))));
        WorkloadSelector selector = WorkloadSelector.queriesAndProbes(
                List.of("/documents/love", "/documents/time"), catalog);
        FaultLoadConfig config = FaultLoadConfig.dropOnSaturation(
                50.0, Optional.empty(), Duration.ofSeconds(2), 32);
        MutableClock clock = new MutableClock(T0);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        RecordingSink sink = new RecordingSink();

        CountDownLatch slowFirstStarted = new CountDownLatch(1);
        CountDownLatch releaseSlowFirst = new CountDownLatch(1);
        AtomicInteger probeCalls = new AtomicInteger();

        FaultLoadClient client = new FaultLoadClient() {
            @Override
            public Response execute(String path, Duration timeout) throws InterruptedException {
                return execute(path, timeout, false);
            }

            @Override
            public Response execute(String path, Duration timeout, boolean captureBody) throws InterruptedException {
                if (!captureBody) {
                    if ("/documents/love".equals(path) && slowFirstStarted.getCount() > 0) {
                        slowFirstStarted.countDown();
                        releaseSlowFirst.await(5, TimeUnit.SECONDS);
                    }
                    return new HttpReply(200, Optional.of("ok"), Optional.of("n1-w1"), Optional.of("n1"), Optional.empty());
                }
                int probeCall = probeCalls.incrementAndGet();
                return switch (probeCall) {
                    case 1 -> new HttpReply(200, Optional.of("p1"), Optional.of("n1-w1"), Optional.of("n1"),
                            Optional.empty(), Optional.of("{\"total\":2,\"results\":[{\"book_id\":1},{\"book_id\":2}]}"));
                    case 2 -> new HttpReply(200, Optional.of("p2"), Optional.of("n1-w1"), Optional.of("n1"),
                            Optional.empty(), Optional.of("{\"total\":1,\"results\":[{\"book_id\":99}]}"));
                    case 3 -> new HttpReply(503, Optional.of("p3"), Optional.empty(), Optional.empty(), Optional.empty());
                    case 4 -> new TimedOut("timeout");
                    default -> new ConnectionFailed("refused");
                };
            }
        };

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
             OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                     config, selector, new ProbeResponseValidator(), client, sink, clock, scheduler, executor)) {
            generator.start();

            scheduler.fireTick();
            assertTrue(slowFirstStarted.await(2, TimeUnit.SECONDS));

            for (int tick = 2; tick <= 25; tick++) {
                scheduler.fireTick();
            }
            assertTrue(sink.awaitCount(24, Duration.ofSeconds(2)));
            releaseSlowFirst.countDown();
            assertTrue(sink.awaitCount(25, Duration.ofSeconds(2)));

            OpenLoopLoadGenerator.RunSummary summary = generator.stop();
            assertEquals(25L, summary.scheduledCount());
            assertEquals(25L, summary.accountedCount());
            assertEquals(22L, summary.completedCount());
            assertEquals(1L, summary.httpErrorCount());
            assertEquals(1L, summary.timeoutCount());
            assertEquals(1L, summary.connectionErrorCount());
            assertEquals(1L, summary.incorrectProbeCount());
        }

        List<FaultLoadSample> samples = sink.sortedSamples();
        assertEquals(25, samples.size());
        long probeSamples = samples.stream().filter(FaultLoadSample::isProbe).count();
        long normalSamples = samples.stream().filter(s -> !s.isProbe()).count();
        assertEquals(5L, probeSamples);
        assertEquals(20L, normalSamples);

        FaultLoadSample validProbe = samples.get(4);
        assertEquals(FaultLoadSample.Outcome.COMPLETED, validProbe.outcome());
        assertTrue(validProbe.probeValidation().isValid());

        FaultLoadSample wrongProbe = samples.get(9);
        assertEquals(FaultLoadSample.Outcome.COMPLETED, wrongProbe.outcome());
        assertTrue(wrongProbe.isIncorrectProbe());
        assertEquals(ProbeValidationResult.Status.INCORRECT_BOOK_IDS, wrongProbe.probeValidation().status());

        FaultLoadSample http503Probe = samples.get(14);
        assertEquals(FaultLoadSample.Outcome.HTTP_ERROR, http503Probe.outcome());
        assertEquals(ProbeValidationResult.Status.NOT_APPLICABLE, http503Probe.probeValidation().status());

        FaultLoadSample timeoutProbe = samples.get(19);
        assertEquals(FaultLoadSample.Outcome.TIMEOUT, timeoutProbe.outcome());
        assertEquals(ProbeValidationResult.Status.NOT_APPLICABLE, timeoutProbe.probeValidation().status());

        FaultLoadSample connErrProbe = samples.get(24);
        assertEquals(FaultLoadSample.Outcome.CONNECTION_ERROR, connErrProbe.outcome());
        assertEquals(ProbeValidationResult.Status.NOT_APPLICABLE, connErrProbe.probeValidation().status());
    }

    @Test
    void recoversAfterSaturationBurstAndAccountsEveryTickDuringConcurrentStop() throws Exception {
        FaultLoadConfig config = FaultLoadConfig.dropOnSaturation(
                50.0, Optional.empty(), Duration.ofSeconds(2), 1);
        MutableClock clock = new MutableClock(T0);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        RecordingSink sink = new RecordingSink();
        CountDownLatch firstInFlight = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        FaultLoadClient client = (path, timeout) -> {
            if (firstInFlight.getCount() > 0) {
                firstInFlight.countDown();
                releaseFirst.await(5, TimeUnit.SECONDS);
            }
            return new FaultLoadClient.HttpReply(200, Optional.of("ok"), Optional.empty(), Optional.empty(), Optional.empty());
        };

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
             OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                     config, List.of("/documents/burst"), client, sink, clock, scheduler, executor)) {
            generator.start();
            scheduler.fireTick();
            assertTrue(firstInFlight.await(2, TimeUnit.SECONDS));

            clock.set(T0.plusMillis(100));
            scheduler.fireTick();
            scheduler.fireTick();
            assertTrue(sink.awaitCount(2, Duration.ofSeconds(2)));

            releaseFirst.countDown();
            assertTrue(sink.awaitCount(3, Duration.ofSeconds(2)));

            clock.set(T0.plusMillis(120));
            scheduler.fireTick();
            assertTrue(sink.awaitCount(4, Duration.ofSeconds(2)));

            OpenLoopLoadGenerator.RunSummary summary = generator.stop();
            assertEquals(4L, summary.scheduledCount());
            assertEquals(2L, summary.completedCount());
            assertEquals(2L, summary.saturatedCount());
            assertEquals(4L, summary.accountedCount());
            assertEquals(4, sink.sortedSamples().size());
            assertEquals(0, sink.writesAfterClose());
            assertEquals(Optional.of(Duration.ofMillis(60)), sink.sortedSamples().get(3).schedulingLag());
        }

        MutableClock raceClock = new MutableClock(T0);
        ManualTickScheduler raceScheduler = new ManualTickScheduler();
        RecordingSink raceSink = new RecordingSink();
        FaultLoadClient fastClient = (path, timeout) -> new FaultLoadClient.HttpReply(
                200, Optional.of("r"), Optional.empty(), Optional.empty(), Optional.empty());

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                    FaultLoadConfig.dropOnSaturation(100.0, Optional.empty(), Duration.ofSeconds(1), 8),
                    List.of("/documents/race"),
                    fastClient,
                    raceSink,
                    raceClock,
                    raceScheduler,
                    executor);
            generator.start();
            CountDownLatch firingStarted = new CountDownLatch(1);
            var ticker = executor.submit(() -> {
                firingStarted.countDown();
                for (int i = 0; i < 100 && !generator.isStopping(); i++) {
                    raceScheduler.fireTick();
                }
            });
            assertTrue(firingStarted.await(2, TimeUnit.SECONDS));
            OpenLoopLoadGenerator.RunSummary summary = generator.stop();
            ticker.get(5, TimeUnit.SECONDS);

            assertEquals(summary.scheduledCount(), summary.accountedCount());
            assertEquals(summary.scheduledCount(), raceSink.sortedSamples().size());
            assertEquals(0, raceSink.writesAfterClose());
            assertEquals(1, raceSink.closeCount());
        }
    }

    @Test
    void sinkRuntimeExceptionsDoNotDoubleCountOrBreakSubsequentTicksAndClientStillCloses() throws Exception {
        FaultLoadConfig config = FaultLoadConfig.dropOnSaturation(
                50.0, Optional.empty(), Duration.ofSeconds(2), 4);
        MutableClock clock = new MutableClock(T0);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        AtomicInteger clientClosed = new AtomicInteger();
        AtomicInteger sinkCalls = new AtomicInteger();
        CountDownLatch twoSinkCalls = new CountDownLatch(2);

        FaultLoadClient client = new FaultLoadClient() {
            @Override
            public Response execute(String path, Duration timeout) {
                return new HttpReply(200, Optional.of("ok"), Optional.empty(), Optional.empty(), Optional.empty());
            }

            @Override
            public void close() {
                clientClosed.incrementAndGet();
            }
        };

        FaultLoadSampleSink failingSink = new FaultLoadSampleSink() {
            @Override
            public void onSample(FaultLoadSample sample) {
                sinkCalls.incrementAndGet();
                twoSinkCalls.countDown();
                throw new IllegalStateException("simulated sink write failure");
            }

            @Override
            public void close() {
                throw new IllegalStateException("simulated sink close failure");
            }
        };

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                    config, List.of("/documents/sink-err"), client, failingSink, clock, scheduler, executor);
            generator.start();
            scheduler.fireTick();
            scheduler.fireTick();
            assertTrue(twoSinkCalls.await(2, TimeUnit.SECONDS));

            IllegalStateException closeFailure = assertThrows(IllegalStateException.class, generator::stop);
            assertTrue(closeFailure.getMessage().contains("simulated sink close failure"));
            OpenLoopLoadGenerator.RunSummary summary = generator.summary();
            assertEquals(2L, summary.scheduledCount());
            assertEquals(2L, summary.completedCount());
            assertEquals(0L, summary.connectionErrorCount());
            assertEquals(2L, summary.accountedCount());
            assertEquals(2, sinkCalls.get());
            assertEquals(1, clientClosed.get());
        }
    }

    @Test
    void clientRuntimeExceptionAndNullResponseClassifyOnceAsConnectionErrorWithoutPermitLeak() {
        FaultLoadConfig config = FaultLoadConfig.dropOnSaturation(
                50.0, Optional.empty(), Duration.ofSeconds(2), 1);
        MutableClock clock = new MutableClock(T0);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        RecordingSink sink = new RecordingSink();
        AtomicInteger calls = new AtomicInteger();

        FaultLoadClient erraticClient = (path, timeout) -> switch (calls.incrementAndGet()) {
            case 1 -> throw new IllegalStateException("unexpected client failure");
            case 2 -> null;
            default -> new FaultLoadClient.HttpReply(200, Optional.of("ok-3"), Optional.empty(), Optional.empty(), Optional.empty());
        };

        try (ExecutorService executor = Executors.newSingleThreadExecutor();
             OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                     config, List.of("/documents/erratic"), erraticClient, sink, clock, scheduler, executor)) {
            generator.start();
            scheduler.fireTick();
            assertTrue(sink.awaitCount(1, Duration.ofSeconds(2)));
            scheduler.fireTick();
            assertTrue(sink.awaitCount(2, Duration.ofSeconds(2)));
            scheduler.fireTick();
            assertTrue(sink.awaitCount(3, Duration.ofSeconds(2)));

            OpenLoopLoadGenerator.RunSummary summary = generator.stop();
            assertEquals(3L, summary.scheduledCount());
            assertEquals(1L, summary.completedCount());
            assertEquals(2L, summary.connectionErrorCount());
            assertEquals(3L, summary.accountedCount());
        }

        List<FaultLoadSample> samples = sink.sortedSamples();
        assertEquals(FaultLoadSample.Outcome.CONNECTION_ERROR, samples.get(0).outcome());
        assertEquals(FaultLoadSample.Outcome.CONNECTION_ERROR, samples.get(1).outcome());
        assertEquals(FaultLoadSample.Outcome.COMPLETED, samples.get(2).outcome());
    }

    @Test
    void cancelsQueuedBoundedWaitAndInFlightTasksWithExactAccounting() throws Exception {
        FaultLoadConfig config = FaultLoadConfig.boundedWaitOnSaturation(
                50.0, Optional.empty(), Duration.ofSeconds(5), 1, Duration.ofSeconds(5), 1);
        MutableClock clock = new MutableClock(T0);
        ManualTickScheduler scheduler = new ManualTickScheduler();
        RecordingSink sink = new RecordingSink();
        CountDownLatch inFlightStarted = new CountDownLatch(1);

        FaultLoadClient blockingClient = (path, timeout) -> {
            inFlightStarted.countDown();
            new CountDownLatch(1).await();
            return new FaultLoadClient.HttpReply(200, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        };

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            OpenLoopLoadGenerator generator = new OpenLoopLoadGenerator(
                    config, List.of("/documents/wait-cancel"), blockingClient, sink, clock, scheduler, executor);
            generator.start();
            scheduler.fireTick();
            assertTrue(inFlightStarted.await(2, TimeUnit.SECONDS));

            scheduler.fireTick();
            OpenLoopLoadGenerator.RunSummary summary = generator.cancel();

            assertEquals(2L, summary.scheduledCount());
            assertEquals(2L, summary.cancelledCount());
            assertEquals(2L, summary.accountedCount());
            assertEquals(0, generator.activeTaskCount());
        }

        List<FaultLoadSample> samples = sink.sortedSamples();
        assertEquals(2, samples.size());
        assertTrue(samples.get(0).startedAt().isPresent());
        assertTrue(samples.get(0).latencyMicros().isPresent());
        assertTrue(samples.get(1).startedAt().isEmpty());
        assertTrue(samples.get(1).latencyMicros().isEmpty());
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

    private static boolean activeTasksSettleAt(OpenLoopLoadGenerator generator, int expected, Duration timeout)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (generator.activeTaskCount() != expected) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            Thread.sleep(SETTLE_POLL);
        }
        return true;
    }
}
