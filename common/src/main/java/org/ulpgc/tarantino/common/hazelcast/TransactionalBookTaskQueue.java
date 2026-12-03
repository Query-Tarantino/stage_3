package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.transaction.TransactionContext;
import com.hazelcast.transaction.TransactionOptions;
import com.hazelcast.transaction.TransactionalQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.messaging.BookTasks;
import org.ulpgc.tarantino.common.model.BookTask;

import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * The take of {@code TARANTINO_QUEUE_TAKE=transactional} (SPEC §4.2): the first poll of a job opens a Hazelcast
 * transaction with {@code TARANTINO_TAKE_TIMEOUT_SECONDS} as its timeout, every message of the job is taken inside it,
 * and {@link #acknowledge()} commits it after the job. Anything that fails rolls the take back, so a message is never
 * committed with a job that did not process it. Hazelcast rolls back the take of a member it removes, but does not
 * always give its messages back; step 4 of SPEC §5.3 enqueues those books again. A transactional queue has no
 * {@code drainTo}, so {@link #drain} polls without waiting; a poll that takes nothing ends a transaction that holds
 * nothing, and offers stay outside any transaction. A message that is not a {@link BookTask} is logged and taken with
 * the job, so the commit removes it instead of putting it back first in the queue. Hazelcast allows one transaction per
 * thread, and a handle belongs to one thread.
 */
public final class TransactionalBookTaskQueue implements BookTasks {

    private static final Logger LOGGER = LoggerFactory.getLogger(TransactionalBookTaskQueue.class);

    private final HazelcastInstance instance;
    private final String name;
    private final TransactionOptions options;
    private TransactionContext transaction;
    private int taken;

    public TransactionalBookTaskQueue(HazelcastInstance instance, String name, Duration takeTimeout) {
        this.instance = instance;
        this.name = name;
        this.options = new TransactionOptions().setTimeout(takeTimeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void offer(BookTask task) {
        instance.<String>getQueue(name).offer(TarantinoJson.write(task));
    }

    @Override
    public Optional<BookTask> poll(Duration wait) throws InterruptedException {
        try {
            Optional<BookTask> task = Optional.ofNullable(queue().poll(wait.toMillis(), TimeUnit.MILLISECONDS)).flatMap(this::taken);
            endIfNothingTaken();
            return task;
        } catch (InterruptedException | RuntimeException e) {
            rollBack();
            throw e;
        }
    }

    @Override
    public List<BookTask> drain(int max) {
        try {
            return drained(queue(), max);
        } catch (RuntimeException e) {
            rollBack();
            throw e;
        }
    }

    /**
     * Commits the take. A take that cannot commit, because it outlived its timeout or its member left, is rolled back,
     * and its messages are back in the queue if Hazelcast still holds them.
     */
    @Override
    public void acknowledge() {
        if (transaction == null) {
            return;
        }
        try {
            transaction.commitTransaction();
            end();
        } catch (RuntimeException e) {
            LOGGER.warn("Could not commit the take of {} messages from {}: {}", taken, name, e.getMessage());
            rollBack();
        }
    }

    /** Gives back what was taken and not acknowledged. */
    @Override
    public void close() {
        rollBack();
    }

    private List<BookTask> drained(TransactionalQueue<String> queue, int max) {
        List<BookTask> drained = new ArrayList<>();
        String message;
        while (drained.size() < max && (message = queue.poll()) != null) {
            taken(message).ifPresent(drained::add);
        }
        endIfNothingTaken();
        return drained;
    }

    private TransactionalQueue<String> queue() {
        if (transaction == null) {
            transaction = instance.newTransactionContext(options);
            transaction.beginTransaction();
        }
        return transaction.getQueue(name);
    }

    private Optional<BookTask> taken(String message) {
        taken++;
        try {
            return Optional.of(TarantinoJson.read(message, BookTask.class));
        } catch (UncheckedIOException e) {
            LOGGER.error("Dropped a message of {} that is not a BookTask: {}", name, message);
            return Optional.empty();
        }
    }

    private void endIfNothingTaken() {
        if (taken == 0) {
            rollBack();
        }
    }

    private void rollBack() {
        if (transaction == null) {
            return;
        }
        try {
            transaction.rollbackTransaction();
        } catch (RuntimeException e) {
            LOGGER.warn("Could not roll back the take from {}: {}", name, e.getMessage());
        } finally {
            end();
        }
    }

    private void end() {
        transaction = null;
        taken = 0;
    }
}
