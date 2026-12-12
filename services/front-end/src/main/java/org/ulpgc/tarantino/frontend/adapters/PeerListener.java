package org.ulpgc.tarantino.frontend.adapters;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Starts the peer API of this desktop service, and tries again every {@code retry} while another process holds its port,
 * so the service joins its group once the port is free instead of staying unreachable (SPEC §14.4).
 */
public final class PeerListener implements AutoCloseable {

    private static final String THREAD = "peer-listener";

    private final BooleanSupplier start;
    private final Duration retry;
    private final ScheduledExecutorService attempts = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name(THREAD).daemon(true).factory());

    public PeerListener(BooleanSupplier start, Duration retry) {
        this.start = start;
        this.retry = retry;
    }

    public PeerListener start() {
        attempts.execute(this::attempt);
        return this;
    }

    private void attempt() {
        if (start.getAsBoolean()) {
            attempts.shutdown();
            return;
        }
        attempts.schedule(this::attempt, retry.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        attempts.shutdownNow();
    }
}
