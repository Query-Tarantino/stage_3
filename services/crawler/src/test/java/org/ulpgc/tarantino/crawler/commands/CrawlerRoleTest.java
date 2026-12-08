package org.ulpgc.tarantino.crawler.commands;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.TransitionLog;
import org.ulpgc.tarantino.common.roles.RoleState;
import org.ulpgc.tarantino.crawler.ports.DownloadQueue;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrawlerRoleTest {

    private static final int PARALLEL = 3;
    private static final Duration EMPTY_QUEUE_WAIT = Duration.ofMillis(10);
    private static final Duration JOIN_WITHIN = Duration.ofSeconds(5);

    private final List<Thread> threads = new CopyOnWriteArrayList<>();

    @AfterEach
    void stopWhatIsLeft() {
        threads.forEach(Thread::interrupt);
    }

    @Test
    void startsEachDownloadWorkerOnItsOwnNamedThread() {
        CrawlerRole role = role();

        role.start();

        assertEquals(RoleState.ACTIVE, role.state());
        assertEquals(List.of("download-0", "download-1", "download-2"), threads.stream().map(Thread::getName).toList());
    }

    @Test
    void isStoppedOnceEveryDownloadWorkerHasExited() throws InterruptedException {
        CrawlerRole role = role();
        role.start();

        role.stop();
        joinAll();

        assertEquals(RoleState.STOPPED, role.state());
    }

    @Test
    void ignoresAStopAskedAgainOrBeforeItStarted() throws InterruptedException {
        CrawlerRole role = role();
        role.stop();
        assertEquals(RoleState.STOPPED, role.state());

        role.start();
        role.stop();
        role.stop();
        joinAll();

        assertEquals(RoleState.STOPPED, role.state());
        assertEquals(PARALLEL, threads.size());
    }

    @Test
    void startsNewDownloadWorkersOnlyOnceStopped() throws InterruptedException {
        CrawlerRole role = role();
        role.start();
        role.start();
        assertEquals(PARALLEL, threads.size());

        role.stop();
        joinAll();
        role.start();

        assertEquals(RoleState.ACTIVE, role.state());
        assertEquals(2 * PARALLEL, threads.size());
    }

    @Test
    void staysStoppedWhenItsDownloadWorkersCannotBeBuilt() {
        CrawlerRole role = new CrawlerRole(() -> {
            throw new IllegalStateException("The broker does not answer");
        }, PARALLEL, this::thread);

        assertThrows(IllegalStateException.class, role::start);

        assertEquals(RoleState.STOPPED, role.state());
        assertTrue(threads.isEmpty());
    }

    @Test
    void isStoppedOnlyOnceTheThreadsItStartedExitWhenAnotherCannotStart() throws InterruptedException {
        CountDownLatch polling = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CrawlerRole role = new CrawlerRole(() -> heldWorker(polling, release), PARALLEL, (name, worker) -> {
            if (!threads.isEmpty()) {
                awaitWithin(polling);
                throw new IllegalStateException("No thread for " + name);
            }
            return thread(name, worker);
        });

        assertThrows(IllegalStateException.class, role::start);
        assertEquals(RoleState.STOPPING, role.state());

        release.countDown();
        joinAll();

        assertEquals(RoleState.STOPPED, role.state());
        assertEquals(1, threads.size());
    }

    private CrawlerRole role() {
        return new CrawlerRole(CrawlerRoleTest::idleWorker, PARALLEL, this::thread);
    }

    private Thread thread(String name, Runnable worker) {
        Thread thread = Thread.ofPlatform().name(name).start(worker);
        threads.add(thread);
        return thread;
    }

    private void joinAll() throws InterruptedException {
        for (Thread thread : new ArrayList<>(threads)) {
            assertTrue(thread.join(JOIN_WITHIN), thread.getName() + " did not exit");
        }
    }

    private static DownloadWorker idleWorker() {
        return workerOn(wait -> {
            Thread.sleep(EMPTY_QUEUE_WAIT);
            return Optional.empty();
        });
    }

    private static void awaitWithin(CountDownLatch latch) {
        try {
            assertTrue(latch.await(JOIN_WITHIN.toMillis(), TimeUnit.MILLISECONDS), "download-0 did not poll its queue");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static DownloadWorker heldWorker(CountDownLatch polling, CountDownLatch release) {
        return workerOn(wait -> {
            polling.countDown();
            release.await();
            return Optional.empty();
        });
    }

    private static DownloadWorker workerOn(DownloadQueue queue) {
        DownloadBookCommand neverUsed = new DownloadBookCommand(null, null, null, task -> {
        }, task -> {
        }, new TransitionLog(new WorkerIdentity("n1-w1", "n1")), Clock.systemUTC(), point -> {
        }, renewal -> null);
        return new DownloadWorker(queue, neverUsed, point -> {
        });
    }
}
