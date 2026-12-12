package org.ulpgc.tarantino.bench.faultload;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Open-loop load generator engine for {@code bench fault-load} (SPEC §4.7, §8.4 and §12.4).
 *
 * <p>Schedules requests at a fixed inter-arrival interval derived from {@link FaultLoadConfig#ratePerSecond()} without
 * waiting for previous requests to complete. Requests are selected deterministically by {@link WorkloadSelector}
 * (supporting 4:1 normal-to-probe interleaving), executed concurrently on virtual threads bounded by
 * {@link FaultLoadConfig#maxInFlight()}, and validated semantically via {@link ProbeResponseValidator} when an HTTP 200
 * probe completes. Every scheduled tick produces exactly one {@link FaultLoadSample} delivered to
 * {@link FaultLoadSampleSink}.</p>
 */
public final class OpenLoopLoadGenerator implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(OpenLoopLoadGenerator.class);
    private static final int HTTP_OK = 200;
    private static final long NANOS_PER_MICRO = 1_000L;
    private static final long NANOS_PER_MILLI = 1_000_000L;

    /** Minimal fixed-rate scheduler seam allowing deterministic tests without real timers or sleeps. */
    public interface TickScheduler {

        /** Schedules {@code tickAction} at a fixed rate of {@code interval} starting immediately. */
        AutoCloseable scheduleAtFixedRate(Runnable tickAction, Duration interval);

        /** Shuts down scheduler resources immediately. */
        void shutdownNow();
    }

    /** Immutable summary counters across all scheduled ticks of a run. */
    public record RunSummary(
            long scheduledCount,
            long completedCount,
            long httpErrorCount,
            long timeoutCount,
            long connectionErrorCount,
            long saturatedCount,
            long cancelledCount,
            long incorrectProbeCount) {

        /** Sum of all terminal outcome counters; equals {@link #scheduledCount()} once stopped cleanly. */
        public long accountedCount() {
            return completedCount + httpErrorCount + timeoutCount
                    + connectionErrorCount + saturatedCount + cancelledCount;
        }
    }

    private final FaultLoadConfig config;
    private final WorkloadSelector selector;
    private final ProbeResponseValidator probeValidator;
    private final FaultLoadClient client;
    private final FaultLoadSampleSink sink;
    private final Clock clock;
    private final TickScheduler tickScheduler;
    private final boolean ownsTickScheduler;
    private final ExecutorService requestExecutor;
    private final boolean ownsRequestExecutor;

    private final Semaphore inFlightPermits;
    private final Semaphore pendingWaiterPermits;
    private final Set<TrackedTask> activeTasks = ConcurrentHashMap.newKeySet();

    private final Object scheduleLock = new Object();
    private final Object activeTasksLock = new Object();
    private final Object sinkLock = new Object();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final CountDownLatch shutdownComplete = new CountDownLatch(1);
    private volatile boolean sinkClosed = false;

    private int activeTaskCount = 0;
    private Instant startInstant;
    private long nextSequence = 0L;
    private AutoCloseable scheduledHandle;

    private final AtomicLong scheduledCount = new AtomicLong();
    private final AtomicLong completedCount = new AtomicLong();
    private final AtomicLong httpErrorCount = new AtomicLong();
    private final AtomicLong timeoutCount = new AtomicLong();
    private final AtomicLong connectionErrorCount = new AtomicLong();
    private final AtomicLong saturatedCount = new AtomicLong();
    private final AtomicLong cancelledCount = new AtomicLong();
    private final AtomicLong incorrectProbeCount = new AtomicLong();

    /** Creates a normal-query open-loop generator backed by a daemon scheduler and virtual-thread workers. */
    public OpenLoopLoadGenerator(
            FaultLoadConfig config,
            List<String> paths,
            FaultLoadClient client,
            FaultLoadSampleSink sink,
            Clock clock) {
        this(config, WorkloadSelector.queriesOnly(paths), new ProbeResponseValidator(), client, sink, clock);
    }

    /** Creates an open-loop generator using {@link WorkloadSelector} and {@link ProbeResponseValidator}. */
    public OpenLoopLoadGenerator(
            FaultLoadConfig config,
            WorkloadSelector selector,
            ProbeResponseValidator probeValidator,
            FaultLoadClient client,
            FaultLoadSampleSink sink,
            Clock clock) {
        this(
                config,
                selector,
                probeValidator,
                client,
                sink,
                clock,
                new ScheduledExecutorTickScheduler(),
                true,
                Executors.newVirtualThreadPerTaskExecutor(),
                true);
    }

    /** Creates a normal-query open-loop generator with injectable scheduler and executor for deterministic testing. */
    public OpenLoopLoadGenerator(
            FaultLoadConfig config,
            List<String> paths,
            FaultLoadClient client,
            FaultLoadSampleSink sink,
            Clock clock,
            TickScheduler tickScheduler,
            ExecutorService requestExecutor) {
        this(
                config,
                WorkloadSelector.queriesOnly(paths),
                new ProbeResponseValidator(),
                client,
                sink,
                clock,
                tickScheduler,
                false,
                requestExecutor,
                false);
    }

    /** Creates an open-loop generator with injectable selector, validator, scheduler and executor for testing. */
    public OpenLoopLoadGenerator(
            FaultLoadConfig config,
            WorkloadSelector selector,
            ProbeResponseValidator probeValidator,
            FaultLoadClient client,
            FaultLoadSampleSink sink,
            Clock clock,
            TickScheduler tickScheduler,
            ExecutorService requestExecutor) {
        this(config, selector, probeValidator, client, sink, clock, tickScheduler, false, requestExecutor, false);
    }

    private OpenLoopLoadGenerator(
            FaultLoadConfig config,
            WorkloadSelector selector,
            ProbeResponseValidator probeValidator,
            FaultLoadClient client,
            FaultLoadSampleSink sink,
            Clock clock,
            TickScheduler tickScheduler,
            boolean ownsTickScheduler,
            ExecutorService requestExecutor,
            boolean ownsRequestExecutor) {
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.selector = Objects.requireNonNull(selector, "selector must not be null");
        this.probeValidator = Objects.requireNonNull(probeValidator, "probeValidator must not be null");
        this.client = Objects.requireNonNull(client, "client must not be null");
        this.sink = Objects.requireNonNull(sink, "sink must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.tickScheduler = Objects.requireNonNull(tickScheduler, "tickScheduler must not be null");
        this.ownsTickScheduler = ownsTickScheduler;
        this.requestExecutor = Objects.requireNonNull(requestExecutor, "requestExecutor must not be null");
        this.ownsRequestExecutor = ownsRequestExecutor;
        this.inFlightPermits = new Semaphore(config.maxInFlight(), true);
        this.pendingWaiterPermits = new Semaphore(config.maxPendingWaiters(), true);
    }

    /** Starts fixed-rate open-loop scheduling from the current {@link Clock} instant. */
    public void start() {
        if (closed.get()) {
            throw new IllegalStateException("OpenLoopLoadGenerator is already closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("OpenLoopLoadGenerator is already started");
        }
        synchronized (scheduleLock) {
            this.startInstant = clock.instant();
            this.scheduledHandle = tickScheduler.scheduleAtFixedRate(this::onScheduledTick, config.interval());
        }
    }

    /**
     * Triggers one scheduled open-loop tick on the fixed inter-arrival grid
     * {@code startInstant + (seq - 1) * interval}. Never blocks waiting for prior HTTP requests to finish.
     */
    void onScheduledTick() {
        long sequence;
        Instant scheduledAt;
        synchronized (scheduleLock) {
            if (stopping.get() || closed.get()) {
                return;
            }
            if (startInstant == null) {
                startInstant = clock.instant();
            }
            Instant candidateScheduledAt = startInstant.plus(config.interval().multipliedBy(nextSequence));
            if (config.duration().isPresent()
                    && !candidateScheduledAt.isBefore(startInstant.plus(config.duration().get()))) {
                stopSchedulingLocked();
                return;
            }
            sequence = ++nextSequence;
            scheduledAt = candidateScheduledAt;
            scheduledCount.incrementAndGet();
            incrementActiveTask();
        }
        try {
            WorkloadSelector.ScheduledRequest scheduledRequest = selector.select(sequence);
            dispatchScheduledRequest(sequence, scheduledRequest, scheduledAt);
        } finally {
            decrementActiveTask();
        }
    }

    /** Stops scheduling future ticks, waits up to {@code shutdownTimeout} for active tasks, and closes resources. */
    public RunSummary stop() {
        return shutdown(false);
    }

    /** Stops scheduling future ticks, interrupts active tasks immediately, waits for unwind, and closes resources. */
    public RunSummary cancel() {
        return shutdown(true);
    }

    /** Returns a point-in-time snapshot of all request outcome counters. */
    public RunSummary summary() {
        return new RunSummary(
                scheduledCount.get(),
                completedCount.get(),
                httpErrorCount.get(),
                timeoutCount.get(),
                connectionErrorCount.get(),
                saturatedCount.get(),
                cancelledCount.get(),
                incorrectProbeCount.get());
    }

    /** {@code true} when scheduling has been stopped (by duration completion, {@link #stop()} or {@link #cancel()}). */
    public boolean isStopping() {
        return stopping.get();
    }

    /** Number of tasks currently dispatching, executing, or waiting in {@link FaultLoadConfig.SaturationPolicy#BOUNDED_WAIT}. */
    public int activeTaskCount() {
        synchronized (activeTasksLock) {
            return activeTaskCount;
        }
    }

    @Override
    public void close() {
        stop();
    }

    private void dispatchScheduledRequest(
            long sequence,
            WorkloadSelector.ScheduledRequest scheduledRequest,
            Instant scheduledAt) {
        if (config.saturationPolicy() == FaultLoadConfig.SaturationPolicy.DROP) {
            if (!inFlightPermits.tryAcquire()) {
                recordSample(saturatedSample(sequence, scheduledRequest, scheduledAt, clock.instant()));
                return;
            }
            submitWithAcquiredPermit(sequence, scheduledRequest, scheduledAt);
            return;
        }

        if (inFlightPermits.tryAcquire()) {
            submitWithAcquiredPermit(sequence, scheduledRequest, scheduledAt);
            return;
        }
        if (!pendingWaiterPermits.tryAcquire()) {
            recordSample(saturatedSample(sequence, scheduledRequest, scheduledAt, clock.instant()));
            return;
        }
        submitTrackedTask(
                () -> runBoundedWaitThenExecute(sequence, scheduledRequest, scheduledAt),
                () -> {
                    pendingWaiterPermits.release();
                    recordSample(cancelledSample(sequence, scheduledRequest, scheduledAt, Optional.empty(), clock.instant()));
                });
    }

    private void submitWithAcquiredPermit(
            long sequence,
            WorkloadSelector.ScheduledRequest scheduledRequest,
            Instant scheduledAt) {
        submitTrackedTask(
                () -> runWithPermit(sequence, scheduledRequest, scheduledAt),
                () -> {
                    inFlightPermits.release();
                    recordSample(cancelledSample(sequence, scheduledRequest, scheduledAt, Optional.empty(), clock.instant()));
                });
    }

    private void submitTrackedTask(Runnable body, Runnable onNotStarted) {
        incrementActiveTask();
        TrackedTask task = new TrackedTask(onNotStarted);
        try {
            Future<?> future = requestExecutor.submit(() -> {
                if (!task.claim()) {
                    return;
                }
                try {
                    body.run();
                } finally {
                    activeTasks.remove(task);
                    decrementActiveTask();
                }
            });
            task.attachFuture(future);
            activeTasks.add(task);
            if (cancelRequested.get()) {
                cancelTask(task);
            }
            if (future.isDone() && task.isClaimed()) {
                activeTasks.remove(task);
            }
        } catch (RejectedExecutionException e) {
            decrementActiveTask();
            onNotStarted.run();
        }
    }

    private void runBoundedWaitThenExecute(
            long sequence,
            WorkloadSelector.ScheduledRequest scheduledRequest,
            Instant scheduledAt) {
        boolean acquired = false;
        boolean waiterReleased = false;
        FaultLoadSample sample;
        try {
            try {
                acquired = inFlightPermits.tryAcquire(
                        config.maxSaturationWait().toNanos(), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                sample = cancelledSample(sequence, scheduledRequest, scheduledAt, Optional.empty(), clock.instant());
                acquired = false;
                waiterReleased = true;
                pendingWaiterPermits.release();
                recordSample(sample);
                return;
            }
            pendingWaiterPermits.release();
            waiterReleased = true;
            if (!acquired) {
                recordSample(saturatedSample(sequence, scheduledRequest, scheduledAt, clock.instant()));
                return;
            }
            if (Thread.currentThread().isInterrupted()) {
                sample = cancelledSample(sequence, scheduledRequest, scheduledAt, Optional.empty(), clock.instant());
            } else {
                sample = executeSample(sequence, scheduledRequest, scheduledAt);
            }
        } finally {
            if (!waiterReleased) {
                pendingWaiterPermits.release();
            }
            if (acquired) {
                inFlightPermits.release();
            }
        }
        recordSample(sample);
    }

    private void runWithPermit(
            long sequence,
            WorkloadSelector.ScheduledRequest scheduledRequest,
            Instant scheduledAt) {
        FaultLoadSample sample;
        try {
            sample = executeSample(sequence, scheduledRequest, scheduledAt);
        } finally {
            inFlightPermits.release();
        }
        recordSample(sample);
    }

    private FaultLoadSample executeSample(
            long sequence,
            WorkloadSelector.ScheduledRequest scheduledRequest,
            Instant scheduledAt) {
        if (cancelRequested.get() || Thread.currentThread().isInterrupted()) {
            return cancelledSample(sequence, scheduledRequest, scheduledAt, Optional.empty(), clock.instant());
        }
        Instant startedAt = clock.instant();
        String path = scheduledRequest.path();
        try {
            FaultLoadClient.Response response = client.execute(
                    path, config.requestTimeout(), scheduledRequest.isProbe());
            if (response == null) {
                throw new IllegalStateException("FaultLoadClient returned null response");
            }
            Instant completedAt = clock.instant();
            long latencyMicros = Math.max(0L, Duration.between(startedAt, completedAt).toNanos() / NANOS_PER_MICRO);
            return switch (response) {
                case FaultLoadClient.HttpReply reply -> buildHttpReplySample(
                        sequence, scheduledRequest, scheduledAt, startedAt, completedAt, latencyMicros, reply);
                case FaultLoadClient.TimedOut ignored -> new FaultLoadSample(
                        sequence,
                        path,
                        scheduledAt,
                        Optional.of(startedAt),
                        completedAt,
                        OptionalInt.empty(),
                        OptionalLong.of(latencyMicros),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        FaultLoadSample.Outcome.TIMEOUT,
                        scheduledRequest.kind(),
                        ProbeValidationResult.notApplicable());
                case FaultLoadClient.ConnectionFailed ignored -> new FaultLoadSample(
                        sequence,
                        path,
                        scheduledAt,
                        Optional.of(startedAt),
                        completedAt,
                        OptionalInt.empty(),
                        OptionalLong.of(latencyMicros),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        FaultLoadSample.Outcome.CONNECTION_ERROR,
                        scheduledRequest.kind(),
                        ProbeValidationResult.notApplicable());
            };
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return cancelledSample(sequence, scheduledRequest, scheduledAt, Optional.of(startedAt), clock.instant());
        } catch (RuntimeException e) {
            Instant completedAt = clock.instant();
            long latencyMicros = Math.max(0L, Duration.between(startedAt, completedAt).toNanos() / NANOS_PER_MICRO);
            return new FaultLoadSample(
                    sequence,
                    path,
                    scheduledAt,
                    Optional.of(startedAt),
                    completedAt,
                    OptionalInt.empty(),
                    OptionalLong.of(latencyMicros),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    FaultLoadSample.Outcome.CONNECTION_ERROR,
                    scheduledRequest.kind(),
                    ProbeValidationResult.notApplicable());
        }
    }

    private FaultLoadSample buildHttpReplySample(
            long sequence,
            WorkloadSelector.ScheduledRequest scheduledRequest,
            Instant scheduledAt,
            Instant startedAt,
            Instant completedAt,
            long latencyMicros,
            FaultLoadClient.HttpReply reply) {
        boolean isOk = reply.status() == HTTP_OK;
        ProbeValidationResult validation = ProbeValidationResult.notApplicable();
        if (isOk && scheduledRequest.probe().isPresent()) {
            validation = probeValidator.validate(scheduledRequest.probe().get(), reply.body().orElse(null));
        }
        return new FaultLoadSample(
                sequence,
                scheduledRequest.path(),
                scheduledAt,
                Optional.of(startedAt),
                completedAt,
                OptionalInt.of(reply.status()),
                OptionalLong.of(latencyMicros),
                reply.requestId(),
                reply.worker(),
                reply.node(),
                reply.indexVersion(),
                isOk ? FaultLoadSample.Outcome.COMPLETED : FaultLoadSample.Outcome.HTTP_ERROR,
                scheduledRequest.kind(),
                validation);
    }

    private void recordSample(FaultLoadSample sample) {
        switch (sample.outcome()) {
            case COMPLETED -> completedCount.incrementAndGet();
            case HTTP_ERROR -> httpErrorCount.incrementAndGet();
            case TIMEOUT -> timeoutCount.incrementAndGet();
            case CONNECTION_ERROR -> connectionErrorCount.incrementAndGet();
            case SATURATED -> saturatedCount.incrementAndGet();
            case CANCELLED -> cancelledCount.incrementAndGet();
        }
        if (sample.isIncorrectProbe()) {
            incorrectProbeCount.incrementAndGet();
        }
        synchronized (sinkLock) {
            if (!sinkClosed) {
                try {
                    sink.onSample(sample);
                } catch (RuntimeException failure) {
                    LOGGER.warn("FaultLoadSampleSink failed for sequence {}: {}",
                            sample.sequenceNumber(), failure.getMessage());
                }
            }
        }
    }

    private RunSummary shutdown(boolean interruptImmediately) {
        if (!closed.compareAndSet(false, true)) {
            awaitShutdownCompletion();
            return summary();
        }
        try {
            synchronized (scheduleLock) {
                stopSchedulingLocked();
            }
            if (ownsTickScheduler) {
                tickScheduler.shutdownNow();
            }

            boolean allDrained;
            if (interruptImmediately) {
                cancelRequested.set(true);
                cancelAllActiveFutures();
                allDrained = awaitActiveTasks(config.shutdownTimeout());
            } else {
                boolean drained = awaitActiveTasks(config.shutdownTimeout());
                if (!drained) {
                    cancelRequested.set(true);
                    cancelAllActiveFutures();
                    allDrained = awaitActiveTasks(config.shutdownTimeout());
                } else {
                    allDrained = true;
                }
            }
            if (ownsRequestExecutor) {
                requestExecutor.shutdownNow();
            }

            RuntimeException closeFailure = null;
            synchronized (sinkLock) {
                if (!sinkClosed) {
                    sinkClosed = true;
                    try {
                        if (allDrained) {
                            sink.close();
                        } else {
                            sink.abort();
                        }
                    } catch (RuntimeException failure) {
                        closeFailure = failure;
                    }
                }
            }
            try {
                client.close();
            } catch (RuntimeException failure) {
                if (closeFailure == null) {
                    closeFailure = failure;
                } else {
                    closeFailure.addSuppressed(failure);
                }
            }
            if (closeFailure != null) {
                throw closeFailure;
            }
            return summary();
        } finally {
            shutdownComplete.countDown();
        }
    }

    private void awaitShutdownCompletion() {
        try {
            shutdownComplete.await(config.shutdownTimeout().toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void cancelAllActiveFutures() {
        for (TrackedTask task : activeTasks) {
            cancelTask(task);
        }
    }

    private void cancelTask(TrackedTask task) {
        Future<?> future = task.future();
        if (future != null) {
            future.cancel(true);
        }
        if (task.claim()) {
            try {
                task.runNotStarted();
            } finally {
                activeTasks.remove(task);
                decrementActiveTask();
            }
        }
    }

    private static final class TrackedTask {

        private final Runnable onNotStarted;
        private final AtomicBoolean claimed = new AtomicBoolean(false);
        private final AtomicReference<Future<?>> future = new AtomicReference<>();

        TrackedTask(Runnable onNotStarted) {
            this.onNotStarted = onNotStarted;
        }

        void attachFuture(Future<?> submitted) {
            future.set(submitted);
        }

        Future<?> future() {
            return future.get();
        }

        boolean claim() {
            return claimed.compareAndSet(false, true);
        }

        boolean isClaimed() {
            return claimed.get();
        }

        void runNotStarted() {
            onNotStarted.run();
        }
    }

    private void stopSchedulingLocked() {
        stopping.set(true);
        if (scheduledHandle != null) {
            try {
                scheduledHandle.close();
            } catch (Exception ignored) {
            } finally {
                scheduledHandle = null;
            }
        }
    }

    private void incrementActiveTask() {
        synchronized (activeTasksLock) {
            activeTaskCount++;
        }
    }

    private void decrementActiveTask() {
        synchronized (activeTasksLock) {
            activeTaskCount--;
            if (activeTaskCount == 0) {
                activeTasksLock.notifyAll();
            }
        }
    }

    private boolean awaitActiveTasks(Duration timeout) {
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        synchronized (activeTasksLock) {
            while (activeTaskCount > 0) {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0L) {
                    return false;
                }
                try {
                    activeTasksLock.wait(remainingNanos / NANOS_PER_MILLI, (int) (remainingNanos % NANOS_PER_MILLI));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return true;
        }
    }

    private static FaultLoadSample saturatedSample(
            long sequence,
            WorkloadSelector.ScheduledRequest scheduledRequest,
            Instant scheduledAt,
            Instant droppedAt) {
        return new FaultLoadSample(
                sequence,
                scheduledRequest.path(),
                scheduledAt,
                Optional.empty(),
                droppedAt,
                OptionalInt.empty(),
                OptionalLong.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                FaultLoadSample.Outcome.SATURATED,
                scheduledRequest.kind(),
                ProbeValidationResult.notApplicable());
    }

    private static FaultLoadSample cancelledSample(
            long sequence,
            WorkloadSelector.ScheduledRequest scheduledRequest,
            Instant scheduledAt,
            Optional<Instant> startedAt,
            Instant cancelledAt) {
        OptionalLong latency = startedAt.map(start -> OptionalLong.of(
                        Math.max(0L, Duration.between(start, cancelledAt).toNanos() / NANOS_PER_MICRO)))
                .orElseGet(OptionalLong::empty);
        return new FaultLoadSample(
                sequence,
                scheduledRequest.path(),
                scheduledAt,
                startedAt,
                cancelledAt,
                OptionalInt.empty(),
                latency,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                FaultLoadSample.Outcome.CANCELLED,
                scheduledRequest.kind(),
                ProbeValidationResult.notApplicable());
    }

    private static final class ScheduledExecutorTickScheduler implements TickScheduler {

        private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "fault-load-scheduler");
            thread.setDaemon(true);
            return thread;
        });

        @Override
        public AutoCloseable scheduleAtFixedRate(Runnable tickAction, Duration interval) {
            ScheduledFuture<?> future = executor.scheduleAtFixedRate(
                    tickAction, 0L, interval.toNanos(), TimeUnit.NANOSECONDS);
            return () -> future.cancel(false);
        }

        @Override
        public void shutdownNow() {
            executor.shutdownNow();
        }
    }
}
