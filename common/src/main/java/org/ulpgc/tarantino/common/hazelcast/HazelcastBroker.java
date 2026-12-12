package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.core.HazelcastInstance;
import org.ulpgc.tarantino.common.config.QueueTake;
import org.ulpgc.tarantino.common.http.Health;
import org.ulpgc.tarantino.common.messaging.BatchAnnouncements;
import org.ulpgc.tarantino.common.messaging.BookTasks;
import org.ulpgc.tarantino.common.messaging.Broker;

import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The queues and the topic of SPEC §4.2 in Hazelcast. Each queue and the topic are looked up on each use, so it can be
 * built before the client connects or the member starts. A queue handle takes as {@code TARANTINO_QUEUE_TAKE} says.
 */
public final class HazelcastBroker implements Broker {

    private static final Duration NO_TAKE_TIMEOUT = Duration.ZERO;

    private final Supplier<HazelcastInstance> instance;
    private final BooleanSupplier connected;
    private final QueueTake take;
    private final Duration takeTimeout;

    /** {@code instance} gives the client or member on each use, and throws while there is none yet. */
    public HazelcastBroker(Supplier<HazelcastInstance> instance, BooleanSupplier connected, QueueTake take, Duration takeTimeout) {
        this.instance = instance;
        this.connected = connected;
        this.take = take;
        this.takeTimeout = takeTimeout;
    }

    /** The broker of a client, {@code control} or {@code bench}, which offers and counts messages but takes none. */
    public static HazelcastBroker of(HazelcastConnection connection) {
        return new HazelcastBroker(connection::client, connection::connected, QueueTake.PLAIN, NO_TAKE_TIMEOUT);
    }

    @Override
    public BookTasks queue(String name) {
        return switch (take) {
            case TRANSACTIONAL -> new TransactionalBookTaskQueue(instance.get(), name, takeTimeout);
            case PLAIN -> new BookTaskQueue(instance.get(), name);
        };
    }

    @Override
    public BatchAnnouncements announcements() {
        return new BatchPublishedTopic(instance.get());
    }

    @Override
    public int size(String queue) {
        return instance.get().getQueue(queue).size();
    }

    @Override
    public boolean connected() {
        return connected.getAsBoolean();
    }

    @Override
    public String name() {
        return Health.HAZELCAST;
    }

    @Override
    public void close() {
        instance.get().shutdown();
    }
}
