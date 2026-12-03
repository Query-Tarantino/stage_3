package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.transaction.TransactionContext;
import com.hazelcast.transaction.TransactionException;
import com.hazelcast.transaction.TransactionOptions;
import com.hazelcast.transaction.TransactionalQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.messaging.BookTasks;
import org.ulpgc.tarantino.common.model.BookTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * The take of {@code TARANTINO_QUEUE_TAKE=transactional} (SPEC §4.2): the first poll of a job opens a Hazelcast
 * transaction with {@code TARANTINO_TAKE_TIMEOUT_SECONDS} as its timeout, every message of the job is taken inside it,
 * and {@link #acknowledge()} commits it after the job. If the worker dies first, Hazelcast rolls it back and the messages
 * are back in the queue. A transactional queue has no {@code drainTo}, so {@link #drain} polls without waiting; a poll
 * that takes nothing ends a transaction that holds nothing, and offers stay outside any transaction.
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
        Optional<BookTask> task = Optional.ofNullable(queue().poll(wait.toMillis(), TimeUnit.MILLISECONDS)).map(this::taken);
        endIfNothingTaken();
        return task;
    }

    @Override
    public List<BookTask> drain(int max) {
        TransactionalQueue<String> queue = queue();
        List<BookTask> drained = new ArrayList<>();
        String message;
        while (drained.size() < max && (message = queue.poll()) != null) {
            drained.add(taken(message));
        }
        endIfNothingTaken();
        return drained;
    }

    /** Commits the take; a transaction that outlived its timeout cannot commit, and its messages are back in the queue. */
    @Override
    public void acknowledge() {
        if (transaction == null) {
            return;
        }
        try {
            transaction.commitTransaction();
            end();
        } catch (TransactionException e) {
            LOGGER.warn("Could not commit the take of {} messages from {}: {}", taken, name, e.getMessage());
            rollBack();
        }
    }

    /** Gives back what was taken and not acknowledged. */
    @Override
    public void close() {
        if (transaction != null) {
            rollBack();
        }
    }

    private TransactionalQueue<String> queue() {
        if (transaction == null) {
            transaction = instance.newTransactionContext(options);
            transaction.beginTransaction();
        }
        return transaction.getQueue(name);
    }

    private BookTask taken(String message) {
        taken++;
        return TarantinoJson.read(message, BookTask.class);
    }

    private void endIfNothingTaken() {
        if (taken == 0) {
            rollBack();
        }
    }

    private void rollBack() {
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
