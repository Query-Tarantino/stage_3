package org.ulpgc.tarantino.crawler.commands;

import org.ulpgc.tarantino.common.roles.Role;
import org.ulpgc.tarantino.common.roles.RoleNames;
import org.ulpgc.tarantino.common.roles.RoleState;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The role {@code crawler} (SPEC §13.3): {@code start()} starts {@code TARANTINO_PARALLEL_DOWNLOADS} download workers,
 * each on its thread {@code download-<i>}, and {@code stop()} asks each to finish the book it holds; the last thread
 * that returns makes the role {@code STOPPED}, and only then can the role start again.
 */
public class CrawlerRole implements Role {

    private static final String THREAD_PREFIX = "download-";

    private final Supplier<DownloadWorker> workers;
    private final int parallel;
    private final BiFunction<String, Runnable, Thread> threads;
    private volatile RoleState state = RoleState.STOPPED;
    private List<DownloadWorker> running = List.of();
    private int unfinished;

    /** {@code workers} gives a new download worker each time, and {@code threads} starts one on the thread with that name. */
    public CrawlerRole(Supplier<DownloadWorker> workers, int parallel, BiFunction<String, Runnable, Thread> threads) {
        this.workers = workers;
        this.parallel = parallel;
        this.threads = threads;
    }

    @Override
    public String name() {
        return RoleNames.CRAWLER;
    }

    @Override
    public synchronized void start() {
        if (state != RoleState.STOPPED) {
            return;
        }
        state = RoleState.STARTING;
        try {
            List<DownloadWorker> life = Stream.generate(workers).limit(parallel).toList();
            running = life;
            unfinished = life.size();
            state = RoleState.ACTIVE;
            IntStream.range(0, life.size()).forEach(index -> threads.apply(THREAD_PREFIX + index, () -> runUntilStopped(life.get(index))));
        } catch (RuntimeException e) {
            state = RoleState.STOPPED;
            throw e;
        }
    }

    @Override
    public synchronized void stop() {
        if (state != RoleState.ACTIVE) {
            return;
        }
        state = RoleState.STOPPING;
        running.forEach(DownloadWorker::stop);
    }

    @Override
    public RoleState state() {
        return state;
    }

    private void runUntilStopped(DownloadWorker worker) {
        try {
            worker.run();
        } finally {
            finished();
        }
    }

    private synchronized void finished() {
        unfinished--;
        if (unfinished == 0) {
            state = RoleState.STOPPED;
        }
    }
}
