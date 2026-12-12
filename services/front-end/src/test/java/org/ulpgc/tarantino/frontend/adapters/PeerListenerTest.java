package org.ulpgc.tarantino.frontend.adapters;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PeerListenerTest {

    private static final Duration RETRY = Duration.ofMillis(10);
    private static final int TAKEN_TWICE = 2;
    private static final Duration WAIT = Duration.ofSeconds(5);
    private static final Duration LONG_ENOUGH_FOR_MORE_ATTEMPTS = RETRY.multipliedBy(10);

    @Test
    void triesAgainWhileThePortIsTakenAndStopsOnceItListens() throws InterruptedException {
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch listening = new CountDownLatch(1);

        try (PeerListener listener = new PeerListener(() -> {
            boolean started = attempts.incrementAndGet() > TAKEN_TWICE;
            if (started) {
                listening.countDown();
            }
            return started;
        }, RETRY).start()) {
            assertTrue(listening.await(WAIT.toMillis(), TimeUnit.MILLISECONDS));
            Thread.sleep(LONG_ENOUGH_FOR_MORE_ATTEMPTS);
        }

        assertEquals(TAKEN_TWICE + 1, attempts.get());
    }
}
