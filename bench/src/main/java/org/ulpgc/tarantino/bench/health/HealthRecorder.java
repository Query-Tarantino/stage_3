package org.ulpgc.tarantino.bench.health;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.health.ConsulHealthClient.ConsulQueryException;
import org.ulpgc.tarantino.bench.health.HealthSampleSink.HealthPollError;
import org.ulpgc.tarantino.bench.health.HealthSampleSink.HealthSnapshot;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Periodic Consul health polling engine for {@code bench health} (SPEC §12.4).
 *
 * <p>Uses a single-threaded fixed-delay scheduler (default {@code 200 ms}) paired with a single-flight guard so slow
 * Consul queries never overlap or build an unbounded backlog. Temporary Consul failures are logged and reported through
 * {@link HealthSampleSink#onError(HealthPollError)} without stopping subsequent polls.
 */
public final class HealthRecorder implements AutoCloseable {

    public static final Duration DEFAULT_INTERVAL = Duration.ofMillis(200);
    public static final Duration DEFAULT_STOP_TIMEOUT = Duration.ofSeconds(2);

    private static final Logger LOGGER = LoggerFactory.getLogger(HealthRecorder.class);
    private static final String POLL_THREAD = "consul-health";
    private static final Duration FORCE_STOP_WAIT = Duration.ofMillis(500);
    private static final long NANOS_PER_MILLI = 1_000_000L;

    /** Outcome of a single {@link #pollOnce()} invocation. */
    public enum PollOutcome {
        RECORDED,
        ERROR,
        SKIPPED_IN_FLIGHT,
        STOPPED
    }

    private final ConsulHealthClient client;
    private final String serviceName;
    private final HealthSampleSink sink;
    private final Clock clock;
    private final Duration interval;
    private final Duration stopTimeout;
    private final AtomicBoolean pollInFlight = new AtomicBoolean();
    private final Object lifecycleLock = new Object();
    private final Object sinkLock = new Object();
    private final Object pollWaitLock = new Object();
    private volatile boolean stopping;
    private boolean sinkClosed;
    private ScheduledExecutorService scheduler;

    public HealthRecorder(ConsulHealthClient client, HealthSampleSink sink) {
        this(client, ConsulHealthClient.DEFAULT_SERVICE, sink, Clock.systemUTC(), DEFAULT_INTERVAL, DEFAULT_STOP_TIMEOUT);
    }

    public HealthRecorder(
            ConsulHealthClient client,
            String serviceName,
            HealthSampleSink sink,
            Clock clock,
            Duration interval,
            Duration stopTimeout) {
        if (client == null) {
            throw new IllegalArgumentException("ConsulHealthClient is required");
        }
        if (serviceName == null || serviceName.isBlank()) {
            throw new IllegalArgumentException("Service name must not be blank");
        }
        if (sink == null) {
            throw new IllegalArgumentException("HealthSampleSink is required");
        }
        if (clock == null) {
            throw new IllegalArgumentException("Clock is required");
        }
        if (interval == null || interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException("Poll interval must be positive");
        }
        if (stopTimeout == null || stopTimeout.isNegative()) {
            throw new IllegalArgumentException("Stop timeout must not be negative");
        }
        this.client = client;
        this.serviceName = serviceName.trim();
        this.sink = sink;
        this.clock = clock;
        this.interval = interval;
        this.stopTimeout = stopTimeout;
    }

    /**
     * Starts polling at a fixed rate on a single daemon thread, so a slow poll does not stretch the period; idempotent
     * while already running.
     */
    public void start() {
        synchronized (lifecycleLock) {
            if (stopping) {
                throw new IllegalStateException("HealthRecorder has already been stopped");
            }
            if (scheduler != null) {
                return;
            }
            ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon().name(POLL_THREAD).factory());
            scheduler = executor;
            executor.scheduleAtFixedRate(
                    this::scheduledTick, 0L, interval.toNanos(), TimeUnit.NANOSECONDS);
        }
    }

    /** Executes one poll synchronously if no other poll is active and the recorder has not stopped. */
    public PollOutcome pollOnce() {
        if (stopping) {
            return PollOutcome.STOPPED;
        }
        if (!pollInFlight.compareAndSet(false, true)) {
            return PollOutcome.SKIPPED_IN_FLIGHT;
        }
        try {
            if (stopping) {
                return PollOutcome.STOPPED;
            }
            Instant sampledAt = clock.instant();
            try {
                List<ServiceHealth> fetched = client.fetch(serviceName);
                if (fetched == null) {
                    throw new ConsulQueryException(
                            ConsulQueryException.Kind.INVALID_RESPONSE, null, "Consul client returned null instance list");
                }
                List<ServiceHealth> ordered = new ArrayList<>(fetched);
                ordered.sort(ServiceHealth.ORDER);
                deliverSnapshot(new HealthSnapshot(sampledAt, serviceName, ordered));
                return PollOutcome.RECORDED;
            } catch (ConsulQueryException failure) {
                LOGGER.warn("Consul health poll failed ({}): {}", failure.kind(), failure.getMessage());
                deliverError(new HealthPollError(
                        sampledAt, serviceName, failure.kind(), failure.httpStatus(), failure.getMessage()));
                return PollOutcome.ERROR;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return PollOutcome.STOPPED;
            } catch (RuntimeException failure) {
                LOGGER.warn("Consul health poll failed: {}", failure.getMessage());
                deliverError(new HealthPollError(
                        sampledAt, serviceName, ConsulQueryException.Kind.INVALID_RESPONSE, null, failure.getMessage()));
                return PollOutcome.ERROR;
            }
        } finally {
            synchronized (pollWaitLock) {
                pollInFlight.set(false);
                pollWaitLock.notifyAll();
            }
        }
    }

    /** Cooperatively stops future ticks, waits for any active poll to finish, and closes the sink once. */
    @Override
    public void close() throws IOException {
        ScheduledExecutorService executor;
        synchronized (lifecycleLock) {
            stopping = true;
            executor = scheduler;
            scheduler = null;
        }
        if (executor != null) {
            stopExecutor(executor);
        }
        awaitInFlightPoll();
        closeSinkOnce();
    }

    private void scheduledTick() {
        try {
            pollOnce();
        } catch (RuntimeException unexpected) {
            LOGGER.warn("Unexpected error during Consul health poll: {}", unexpected.getMessage(), unexpected);
        }
    }

    private void deliverSnapshot(HealthSnapshot snapshot) {
        synchronized (sinkLock) {
            if (sinkClosed) {
                return;
            }
            try {
                sink.onSnapshot(snapshot);
            } catch (IOException | RuntimeException writeFailure) {
                LOGGER.warn("Could not write health snapshot at {}: {}", snapshot.instant(), writeFailure.getMessage());
            }
        }
    }

    private void deliverError(HealthPollError error) {
        synchronized (sinkLock) {
            if (sinkClosed) {
                return;
            }
            try {
                sink.onError(error);
            } catch (IOException | RuntimeException writeFailure) {
                LOGGER.warn("Could not record health poll error at {}: {}", error.instant(), writeFailure.getMessage());
            }
        }
    }

    private void stopExecutor(ScheduledExecutorService executor) {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(stopTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
                executor.awaitTermination(FORCE_STOP_WAIT.toMillis(), TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private void awaitInFlightPoll() {
        long deadlineNanos = System.nanoTime() + stopTimeout.toNanos();
        synchronized (pollWaitLock) {
            while (pollInFlight.get()) {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0L) {
                    return;
                }
                try {
                    pollWaitLock.wait(remainingNanos / NANOS_PER_MILLI, (int) (remainingNanos % NANOS_PER_MILLI));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private void closeSinkOnce() throws IOException {
        synchronized (sinkLock) {
            if (!sinkClosed) {
                sinkClosed = true;
                sink.close();
            }
        }
    }
}
