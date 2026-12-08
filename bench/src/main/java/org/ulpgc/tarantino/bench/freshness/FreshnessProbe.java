package org.ulpgc.tarantino.bench.freshness;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

/**
 * Times one book's update as {@code SPEC.md} §9 says: its eligible backends are the workers whose
 * {@code /ready/query} answers {@code 200}; one thread per backend asks its own address for the book's term every
 * poll, from just before {@code POST /ingest}, while another reads {@code /index/status} until it says
 * {@code PUBLISHED}, the acknowledged update. A backend gives up {@code giveUp} after that update, and the update
 * itself {@code giveUp} after the {@code POST}. A book the ingest did not queue as new is not timed. Every instant
 * comes from one clock, the operator machine's.
 */
public final class FreshnessProbe {

    private final FreshnessCluster cluster;
    private final Clock clock;
    private final Duration poll;
    private final Duration giveUp;

    public FreshnessProbe(FreshnessCluster cluster, Clock clock, Duration poll, Duration giveUp) {
        this.cluster = cluster;
        this.clock = clock;
        this.poll = poll;
        this.giveUp = giveUp;
    }

    /**
     * One row per eligible backend; the next book may start once this returns. With no eligible backend the book is
     * not ingested and this fails, since nothing could show it.
     */
    public List<FreshnessRow> measure(FreshnessBook book) {
        List<Backend> eligible = cluster.workers().stream().filter(cluster::ready).toList();
        if (eligible.isEmpty()) {
            throw new IllegalStateException("No worker answers 200 on /ready/query, so book " + book.bookId() + " was not ingested");
        }
        Update update = new Update();
        try (ExecutorService pollers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Optional<Instant>>> answers = eligible.stream()
                    .map(backend -> pollers.submit(() -> firstAnswer(backend, book, update)))
                    .toList();
            boolean ingested = false;
            try {
                Instant posted = clock.instant();
                ingested = cluster.ingest(book.bookId());
                if (ingested) {
                    update.settle(until(() -> cluster.published(book.bookId()), posted.plus(giveUp)));
                }
            } finally {
                update.settleIfUnknown();
            }
            boolean queued = ingested;
            return IntStream.range(0, eligible.size())
                    .mapToObj(index -> new FreshnessRow(book, eligible.get(index), queued, update.acknowledgedAt(),
                            queued ? answer(answers.get(index)) : Optional.empty()))
                    .toList();
        }
    }

    private Optional<Instant> firstAnswer(Backend backend, FreshnessBook book, Update update) throws InterruptedException {
        while (!update.gaveUp(clock.instant(), giveUp)) {
            if (cluster.shows(backend, book.term(), book.bookId())) {
                return Optional.of(clock.instant());
            }
            Thread.sleep(poll);
        }
        return Optional.empty();
    }

    /** The first instant the condition holds, read every poll, or nothing once the deadline passes. */
    private Optional<Instant> until(BooleanSupplier condition, Instant deadline) {
        while (clock.instant().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return Optional.of(clock.instant());
            }
            try {
                Thread.sleep(poll);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private static Optional<Instant> answer(Future<Optional<Instant>> answer) {
        try {
            return answer.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (ExecutionException failed) {
            throw new IllegalStateException("A backend's poller failed", failed.getCause());
        }
    }

    /** The acknowledged update, unknown until the status poll settles it, either way. */
    private static final class Update {

        private final AtomicReference<Optional<Instant>> settled = new AtomicReference<>();

        void settle(Optional<Instant> acknowledgedAt) {
            settled.set(acknowledgedAt);
        }

        /** Stops every poller when the update failed before it could be read. */
        void settleIfUnknown() {
            settled.compareAndSet(null, Optional.empty());
        }

        Optional<Instant> acknowledgedAt() {
            return settled.get();
        }

        boolean gaveUp(Instant now, Duration giveUp) {
            Optional<Instant> acknowledgedAt = settled.get();
            return acknowledgedAt != null && acknowledgedAt.map(at -> now.isAfter(at.plus(giveUp))).orElse(true);
        }
    }
}
