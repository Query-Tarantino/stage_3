package org.ulpgc.tarantino.bench.faultload;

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

/**
 * Open-loop load generator engine for {@code bench fault-load} (SPEC §4.7, §8.4 and §12.4).
 *
 * <p>Schedules requests at a fixed inter-arrival interval derived from {@link FaultLoadConfig#ratePerSecond()} without
 * waiting for previous requests to complete. Requests execute concurrently on virtual threads bounded by
 * {@link FaultLoadConfig#maxInFlight()}, applying the configured {@link FaultLoadConfig.SaturationPolicy} so slow
 * responses never stall scheduling or cause unbounded queuing. Every scheduled tick produces exactly one
 * {@link FaultLoadSample} delivered to {@link FaultLoadSampleSink}.</p>
 */
public final class OpenLoopLoadGenerator implements AutoCloseable {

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
            long cancelledCount) {

        /** Sum of all terminal outcome counters; equals {@link #scheduledCount()} once stopped cleanly. */
        public long accountedCount() {
            return completedCount + httpErrorCount + timeoutCount
                    + connectionErrorCount + saturatedCount + cancelledCount;
        }
    }

    private final FaultLoadConfig config;
    private final List<String> paths;
    private final FaultLoadClient client;
    private final FaultLoadSampleSink sink;
    private final Clock clock;
    private final TickScheduler tickScheduler;
    private final boolean ownsTickScheduler;
    private final ExecutorService requestExecutor;
    private final boolean ownsRequestExecutor;

    private final Semaphore inFlightPermits;
    private final Semaphore pendingWaiterPermits;
    private final Set<Future<?>> activeFutures = ConcurrentHashMap.newKeySet();

    private final Object scheduleLock = new Object();
    private final Object activeTasksLock = new Object();
    private final Object sinkLock = new Object();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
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

    /** Creates an open-loop generator backed by a single-thread daemon scheduler and virtual-thread workers. */
    public OpenLoopLoadGenerator(
            FaultLoadConfig config,
            List<String> paths,
            FaultLoadClient client,
            FaultLoadSampleSink sink,
            Clock clock) {
        this(
                config,
                paths,
                client,
                sink,
                clock,
                new ScheduledExecutorTickScheduler(),
                true,
                Executors.newVirtualThreadPerTaskExecutor(),
                true);
    }

    /** Creates an open-loop generator with injectable scheduler and executor for deterministic testing. */
    public OpenLoopLoadGenerator(
            FaultLoadConfig config,
            List<String> paths,
            FaultLoadClient client,
            FaultLoadSampleSink sink,
            Clock clock,
            TickScheduler tickScheduler,
            ExecutorService requestExecutor) {
        this(config, paths, client, sink, clock, tickScheduler, false, requestExecutor, false);
    }

    private OpenLoopLoadGenerator(
            FaultLoadConfig config,
            List<String> paths,
            FaultLoadClient client,
            FaultLoadSampleSink sink,
            Clock clock,
            TickScheduler tickScheduler,
            boolean ownsTickScheduler,
            ExecutorService requestExecutor,
            boolean ownsRequestExecutor) {
        this.config = Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(paths, "paths must not be null");
        if (paths.isEmpty()) {
            throw new IllegalArgumentException("At least one request path is required");
        }
        for (String path : paths) {
            if (path == null || path.isBlank() || !path.startsWith("/")) {
                throw new IllegalArgumentException("Every request path must start with '/': " + path);
            }
        }
        this.paths = List.copyOf(paths);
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
        }
        String path = paths.get((int) ((sequence - 1L) % paths.size()));
        dispatchScheduledRequest(sequence, path, scheduledAt);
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
                cancelledCount.get());
    }

    /** {@code true} when scheduling has been stopped (by duration completion, {@link #stop()} or {@link #cancel()}). */
    public boolean isStopping() {
        return stopping.get();
    }

    /** Number of tasks currently executing or waiting in {@link FaultLoadConfig.SaturationPolicy#BOUNDED_WAIT}. */
    public int activeTaskCount() {
        synchronized (activeTasksLock) {
            return activeTaskCount;
        }
    }

    @Override
    public void close() {
        stop();
    }

    private void dispatchScheduledRequest(long sequence, String path, Instant scheduledAt) {
        if (config.saturationPolicy() == FaultLoadConfig.SaturationPolicy.DROP) {
            if (!inFlightPermits.tryAcquire()) {
                recordSample(saturatedSample(sequence, path, scheduledAt, clock.instant()));
                return;
            }
            submitWithAcquiredPermit(sequence, path, scheduledAt);
            return;
        }

        if (inFlightPermits.tryAcquire()) {
            submitWithAcquiredPermit(sequence, path, scheduledAt);
            return;
        }
        if (!pendingWaiterPermits.tryAcquire()) {
            recordSample(saturatedSample(sequence, path, scheduledAt, clock.instant()));
            return;
        }
        submitTrackedTask(
                () -> runBoundedWaitThenExecute(sequence, path, scheduledAt),
                () -> {
                    pendingWaiterPermits.release();
                    recordSample(cancelledSample(sequence, path, scheduledAt, Optional.empty(), clock.instant()));
                });
    }

    private void submitWithAcquiredPermit(long sequence, String path, Instant scheduledAt) {
        submitTrackedTask(
                () -> runWithPermit(sequence, path, scheduledAt),
                () -> {
                    inFlightPermits.release();
                    recordSample(cancelledSample(sequence, path, scheduledAt, Optional.empty(), clock.instant()));
                });
    }

    private void submitTrackedTask(Runnable body, Runnable onRejected) {
        incrementActiveTask();
        Future<?>[] holder = new Future<?>[1];
        try {
            Future<?> future = requestExecutor.submit(() -> {
                try {
                    body.run();
                } finally {
                    Future<?> submitted = holder[0];
                    if (submitted != null) {
                        activeFutures.remove(submitted);
                    }
                    decrementActiveTask();
                }
            });
            holder[0] = future;
            activeFutures.add(future);
            if (future.isDone()) {
                activeFutures.remove(future);
            }
        } catch (RejectedExecutionException e) {
            decrementActiveTask();
            onRejected.run();
        }
    }

    private void runBoundedWaitThenExecute(long sequence, String path, Instant scheduledAt) {
        boolean acquired = false;
        boolean waiterReleased = false;
        try {
            try {
                acquired = inFlightPermits.tryAcquire(
                        config.maxSaturationWait().toNanos(), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                recordSample(cancelledSample(sequence, path, scheduledAt, Optional.empty(), clock.instant()));
                return;
            } finally {
                pendingWaiterPermits.release();
                waiterReleased = true;
            }
            if (!acquired) {
                recordSample(saturatedSample(sequence, path, scheduledAt, clock.instant()));
                return;
            }
            if (Thread.currentThread().isInterrupted()) {
                recordSample(cancelledSample(sequence, path, scheduledAt, Optional.empty(), clock.instant()));
                return;
            }
            executeAndRecord(sequence, path, scheduledAt);
        } finally {
            if (!waiterReleased) {
                pendingWaiterPermits.release();
            }
            if (acquired) {
                inFlightPermits.release();
            }
        }
    }

    private void runWithPermit(long sequence, String path, Instant scheduledAt) {
        try {
            executeAndRecord(sequence, path, scheduledAt);
        } finally {
            inFlightPermits.release();
        }
    }

    private void executeAndRecord(long sequence, String path, Instant scheduledAt) {
        Instant startedAt = clock.instant();
        try {
            FaultLoadClient.Response response = client.execute(path, config.requestTimeout());
            Instant completedAt = clock.instant();
            long latencyMicros = Math.max(0L, Duration.between(startedAt, completedAt).toNanos() / NANOS_PER_MICRO);
            FaultLoadSample sample = switch (response) {
                case FaultLoadClient.HttpReply reply -> new FaultLoadSample(
                        sequence,
                        path,
                        scheduledAt,
                        Optional.of(startedAt),
                        completedAt,
                        OptionalInt.of(reply.status()),
                        OptionalLong.of(latencyMicros),
                        reply.requestId(),
                        reply.worker(),
                        reply.node(),
                        reply.indexVersion(),
                        reply.status() == HTTP_OK
                                ? FaultLoadSample.Outcome.COMPLETED
                                : FaultLoadSample.Outcome.HTTP_ERROR);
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
                        FaultLoadSample.Outcome.TIMEOUT);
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
                        FaultLoadSample.Outcome.CONNECTION_ERROR);
            };
            recordSample(sample);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            recordSample(cancelledSample(sequence, path, scheduledAt, Optional.of(startedAt), clock.instant()));
        } catch (RuntimeException e) {
            Instant completedAt = clock.instant();
            long latencyMicros = Math.max(0L, Duration.between(startedAt, completedAt).toNanos() / NANOS_PER_MICRO);
            recordSample(new FaultLoadSample(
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
                    FaultLoadSample.Outcome.CONNECTION_ERROR));
        }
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
        synchronized (sinkLock) {
            if (!sinkClosed) {
                sink.onSample(sample);
            }
        }
    }

    private RunSummary shutdown(boolean interruptImmediately) {
        if (!closed.compareAndSet(false, true)) {
            return summary();
        }
        synchronized (scheduleLock) {
            stopSchedulingLocked();
        }
        if (ownsTickScheduler) {
            tickScheduler.shutdownNow();
        }

        if (interruptImmediately) {
            cancelAllActiveFutures();
            awaitActiveTasks(config.shutdownTimeout());
        } else {
            boolean drained = awaitActiveTasks(config.shutdownTimeout());
            if (!drained) {
                cancelAllActiveFutures();
                awaitActiveTasks(config.shutdownTimeout());
            }
        }
        if (ownsRequestExecutor) {
            requestExecutor.shutdownNow();
        }

        synchronized (sinkLock) {
            if (!sinkClosed) {
                sinkClosed = true;
                sink.close();
            }
        }
        client.close();
        return summary();
    }

    private void cancelAllActiveFutures() {
        for (Future<?> future : activeFutures) {
            future.cancel(true);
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
            long sequence, String path, Instant scheduledAt, Instant droppedAt) {
        return new FaultLoadSample(
                sequence,
                path,
                scheduledAt,
                Optional.empty(),
                droppedAt,
                OptionalInt.empty(),
                OptionalLong.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                FaultLoadSample.Outcome.SATURATED);
    }

    private static FaultLoadSample cancelledSample(
            long sequence,
            String path,
            Instant scheduledAt,
            Optional<Instant> startedAt,
            Instant cancelledAt) {
        OptionalLong latency = startedAt.map(start -> OptionalLong.of(
                        Math.max(0L, Duration.between(start, cancelledAt).toNanos() / NANOS_PER_MICRO)))
                .orElseGet(OptionalLong::empty);
        return new FaultLoadSample(
                sequence,
                path,
                scheduledAt,
                startedAt,
                cancelledAt,
                OptionalInt.empty(),
                latency,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                FaultLoadSample.Outcome.CANCELLED);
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
