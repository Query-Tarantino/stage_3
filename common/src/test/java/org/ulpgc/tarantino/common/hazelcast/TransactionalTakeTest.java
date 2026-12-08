package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.core.HazelcastInstance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.messaging.BookTasks;
import org.ulpgc.tarantino.common.model.BookTask;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The take of SPEC §4.2 on two members. Hazelcast allows one transaction per thread, so each worker takes on a thread of
 * its own, as a role's thread does.
 */
class TransactionalTakeTest {

    private static final Instant ENQUEUED_AT = Instant.parse("2026-11-25T10:00:00Z");
    private static final BookTask PRIDE = new BookTask(1342, ENQUEUED_AT);
    private static final BookTask SHERLOCK = new BookTask(1661, ENQUEUED_AT);
    private static final BookTask ALICE = new BookTask(11, ENQUEUED_AT);
    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final Duration SHORT_WAIT = Duration.ofSeconds(1);
    private static final Duration TAKE_TIMEOUT = Duration.ofSeconds(120);
    private static final Duration SHORT_TAKE_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration POLL_PAUSE = Duration.ofMillis(50);

    private final ExecutorService firstWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService secondWorker = Executors.newSingleThreadExecutor();
    private TwoMembers members;

    @BeforeEach
    void startMembers() throws IOException {
        members = TwoMembers.start(Map.of());
    }

    @AfterEach
    void stopMembers() {
        firstWorker.shutdownNow();
        secondWorker.shutdownNow();
        members.close();
    }

    @Test
    void givesBackTheMessagesOfATakeThatOutlivedItsTimeoutWhenItIsAcknowledged() throws Exception {
        String queue = queueOwnedBy(members.first());
        BookTasks late = on(firstWorker, () -> take(members.first(), queue, SHORT_TAKE_TIMEOUT));
        assertEquals(Optional.of(PRIDE), on(firstWorker, () -> {
            late.offer(PRIDE);
            Optional<BookTask> taken = late.poll(WAIT);
            Thread.sleep(SHORT_TAKE_TIMEOUT.plusSeconds(1));
            late.acknowledge();
            return taken;
        }));

        assertEquals(Optional.of(PRIDE), takeAndAcknowledge(queue, WAIT));
    }

    @Test
    void takesAgainWithTheSameHandleAfterACommitThatFailed() throws Exception {
        String queue = queueOwnedBy(members.first());
        BookTasks taking = on(firstWorker, () -> take(members.first(), queue, SHORT_TAKE_TIMEOUT));
        on(firstWorker, () -> {
            taking.offer(PRIDE);
            assertEquals(Optional.of(PRIDE), taking.poll(WAIT));
            Thread.sleep(SHORT_TAKE_TIMEOUT.plusSeconds(1));
            taking.acknowledge();
            assertEquals(Optional.of(PRIDE), taking.poll(WAIT));
            taking.acknowledge();
            return taking;
        });

        assertEquals(0, members.second().getQueue(queue).size());
    }

    @Test
    void doesNotThrowWhenItsMemberLeftBeforeTheCommit() throws Exception {
        String queue = queueOwnedBy(members.second());
        BookTasks taking = on(firstWorker, () -> take(members.first(), queue, TAKE_TIMEOUT));
        assertEquals(Optional.of(PRIDE), on(firstWorker, () -> {
            taking.offer(PRIDE);
            return taking.poll(WAIT);
        }));

        members.first().getLifecycleService().terminate();

        assertDoesNotThrow(() -> on(firstWorker, () -> {
            taking.acknowledge();
            return taking;
        }));
    }

    @Test
    void removesTheMessagesForGoodOnceTheTakeIsAcknowledged() throws Exception {
        String queue = queueOwnedBy(members.first());
        on(firstWorker, () -> {
            BookTasks taking = take(members.first(), queue, TAKE_TIMEOUT);
            List.of(PRIDE, SHERLOCK).forEach(taking::offer);
            assertEquals(Optional.of(PRIDE), taking.poll(WAIT));
            assertEquals(List.of(SHERLOCK), taking.drain(5));
            taking.acknowledge();
            return taking;
        });

        members.first().getLifecycleService().terminate();
        awaitAloneAndSafe(members.second());

        assertEquals(Optional.empty(), takeAndAcknowledge(queue, SHORT_WAIT));
    }

    @Test
    void givesBackWhatAClosedHandleTookWithoutAcknowledging() throws Exception {
        String queue = queueOwnedBy(members.first());
        on(firstWorker, () -> {
            try (BookTasks taking = take(members.first(), queue, TAKE_TIMEOUT)) {
                List.of(PRIDE, SHERLOCK, ALICE).forEach(taking::offer);
                assertEquals(Optional.of(PRIDE), taking.poll(WAIT));
                assertEquals(List.of(SHERLOCK), taking.drain(1));
                return taking;
            }
        });

        assertEquals(3, members.second().getQueue(queue).size());
    }

    @Test
    void removesAMessageThatIsNotABookTaskWithTheJobInsteadOfBlockingTheQueue() throws Exception {
        String queue = queueOwnedBy(members.first());
        members.first().<String>getQueue(queue).offer("not a book task");
        on(firstWorker, () -> {
            BookTasks taking = take(members.first(), queue, TAKE_TIMEOUT);
            taking.offer(PRIDE);
            assertEquals(Optional.empty(), taking.poll(WAIT));
            assertEquals(Optional.of(PRIDE), taking.poll(WAIT));
            taking.acknowledge();
            return taking;
        });

        assertEquals(0, members.second().getQueue(queue).size());
    }

    @Test
    void removesAtOnceATakeOfMessagesThatAreNotBookTasks() throws Exception {
        String queue = queueOwnedBy(members.first());
        members.first().<String>getQueue(queue).offer("not a book task");

        assertEquals(Optional.empty(), on(firstWorker, () -> {
            try (BookTasks taking = take(members.first(), queue, TAKE_TIMEOUT)) {
                return taking.poll(WAIT);
            }
        }));

        assertEquals(0, members.second().getQueue(queue).size());
    }

    @Test
    void startsTheTimeoutOfATakeAtItsFirstMessageNotAtAPollThatFoundNothing() throws Exception {
        String queue = queueOwnedBy(members.first());
        on(firstWorker, () -> {
            BookTasks taking = take(members.first(), queue, SHORT_TAKE_TIMEOUT);
            assertEquals(Optional.empty(), taking.poll(Duration.ZERO));
            assertEquals(List.of(), taking.drain(5));
            Thread.sleep(SHORT_TAKE_TIMEOUT.plusSeconds(1));
            taking.offer(PRIDE);
            assertEquals(Optional.of(PRIDE), taking.poll(WAIT));
            taking.acknowledge();
            return taking;
        });

        assertEquals(0, members.second().getQueue(queue).size());
    }

    private Optional<BookTask> takeAndAcknowledge(String queue, Duration wait) throws Exception {
        return on(secondWorker, () -> {
            BookTasks taking = take(members.second(), queue, TAKE_TIMEOUT);
            Optional<BookTask> task = taking.poll(wait);
            taking.acknowledge();
            return task;
        });
    }

    private static void awaitAloneAndSafe(HazelcastInstance member) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (!(member.getCluster().getMembers().size() == 1 && member.getPartitionService().isClusterSafe())
                && Instant.now().isBefore(deadline)) {
            Thread.sleep(POLL_PAUSE);
        }
    }

    private String queueOwnedBy(HazelcastInstance owner) {
        String queue = "books-to-index-" + UUID.randomUUID();
        while (!owner.getPartitionService().getPartition(queue).getOwner().localMember()) {
            queue = "books-to-index-" + UUID.randomUUID();
        }
        return queue;
    }

    private static BookTasks take(HazelcastInstance member, String queue, Duration timeout) {
        return new TransactionalBookTaskQueue(member, queue, timeout);
    }

    private static <T> T on(ExecutorService worker, Callable<T> action) throws InterruptedException, ExecutionException {
        return worker.submit(action).get();
    }
}
