package org.ulpgc.tarantino.control.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.control.model.ReplicationOutcome;
import org.ulpgc.tarantino.control.model.UnderReplicatedBook;
import org.ulpgc.tarantino.control.ports.DocumentCopies;
import org.ulpgc.tarantino.control.ports.DocumentReplicator;
import org.ulpgc.tarantino.control.ports.NodeWorkers;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RepairDocumentsCommandTest {

    private static final int BOOK = 1342;
    private static final String DIGEST = "9f2c41e1";
    private static final int TWO_COPIES = 2;
    private static final List<String> ORDER = List.of("n4", "n2", "n1", "n3");
    private static final Duration RECONCILE = Duration.ofSeconds(5);
    private static final Duration SLOW_COPY = Duration.ofSeconds(4);

    private final Copies copies = new Copies(List.of(new UnderReplicatedBook(BOOK, DIGEST, List.of("n3", "n1"))));
    private final ManualClock clock = new ManualClock(Instant.parse("2026-12-09T10:00:00Z"));
    private final Replicator replicator = new Replicator(clock);

    @Test
    void copiesTheBookFromANodeThatHoldsItToTheFirstNodeWithoutIt() {
        repair(List.of("n1", "n2", "n4"), worker("n1"), worker("n2"), worker("n4"));

        assertEquals(List.of("n1-w1 -> n4"), replicator.asked);
        assertEquals(List.of(BOOK + " " + DIGEST + " n4"), copies.added);
    }

    @Test
    void triesTheNextNodeWhenTheTargetHasNoAliveWorker() {
        replicator.answers.put("n1-w1 -> n4", ReplicationOutcome.TARGET_WITHOUT_WORKER);

        repair(List.of("n1", "n2", "n4"), worker("n1"), worker("n2"));

        assertEquals(List.of("n1-w1 -> n4", "n1-w1 -> n2"), replicator.asked);
        assertEquals(List.of(BOOK + " " + DIGEST + " n2"), copies.added);
    }

    @Test
    void asksAnotherNodeThatHoldsItWhenOneDoesNot() {
        copies.books = List.of(new UnderReplicatedBook(BOOK, DIGEST, List.of("n1", "n2")));
        replicator.answers.put("n1-w1 -> n4", ReplicationOutcome.NOT_HELD);

        repair(List.of("n1", "n2", "n4"), worker("n1"), worker("n2"), worker("n4"));

        assertEquals(List.of("n1-w1 -> n4", "n2-w1 -> n4"), replicator.asked);
        assertEquals(List.of(BOOK + " " + DIGEST + " n4"), copies.added);
    }

    @Test
    void asksAnotherNodeThatHoldsItWhenOneCannotServeTheCopy() {
        copies.books = List.of(new UnderReplicatedBook(BOOK, DIGEST, List.of("n1", "n2")));
        replicator.answers.put("n1-w1 -> n4", ReplicationOutcome.UNAVAILABLE);

        repair(List.of("n1", "n2", "n4"), worker("n1"), worker("n2"), worker("n4"));

        assertEquals(List.of("n1-w1 -> n4", "n2-w1 -> n4"), replicator.asked);
        assertEquals(List.of(BOOK + " " + DIGEST + " n4"), copies.added);
    }

    @Test
    void asksAHolderThatGaveNoAnswerNoMoreInThatPass() {
        copies.books = List.of(new UnderReplicatedBook(11, DIGEST, List.of("n1", "n2")), new UnderReplicatedBook(12, DIGEST, List.of("n1", "n2")));
        replicator.answers.put("n1-w1 -> n4", ReplicationOutcome.NO_ANSWER);

        repair(List.of("n1", "n2", "n4"), worker("n1"), worker("n2"), worker("n4"));

        assertEquals(List.of("n1-w1 -> n4", "n2-w1 -> n4", "n2-w1 -> n4"), replicator.asked);
        assertEquals(List.of("11 " + DIGEST + " n4", "12 " + DIGEST + " n4"), copies.added);
    }

    @Test
    void keepsAskingAHolderWhoseCopyATargetDidNotAcknowledge() {
        copies.books = List.of(new UnderReplicatedBook(11, DIGEST, List.of("n1", "n2")), new UnderReplicatedBook(12, DIGEST, List.of("n1", "n2")));
        replicator.answers.put("n1-w1 -> n4", ReplicationOutcome.UNAVAILABLE);
        replicator.answers.put("n2-w1 -> n4", ReplicationOutcome.UNAVAILABLE);

        repair(List.of("n1", "n2", "n4"), worker("n1"), worker("n2"), worker("n4"));

        assertEquals(List.of("n1-w1 -> n4", "n2-w1 -> n4", "n1-w1 -> n4", "n2-w1 -> n4"), replicator.asked);
    }

    @Test
    void leavesTheBookForTheNextPassWhenTheCopyIsNotAcknowledged() {
        replicator.answers.put("n1-w1 -> n4", ReplicationOutcome.UNAVAILABLE);

        repair(List.of("n1", "n2", "n4"), worker("n1"), worker("n2"), worker("n4"));

        assertEquals(List.of("n1-w1 -> n4"), replicator.asked);
        assertEquals(List.of(), copies.added);
    }

    @Test
    void leavesTheRestOfThePassForTheNextOneOnceItsTimeIsUp() {
        copies.books = List.of(new UnderReplicatedBook(11, DIGEST, List.of("n1")), new UnderReplicatedBook(12, DIGEST, List.of("n1")),
                new UnderReplicatedBook(13, DIGEST, List.of("n1")));
        replicator.eachCopyTakes = SLOW_COPY;

        repair(List.of("n1", "n2", "n4"), worker("n1"), worker("n2"), worker("n4"));

        assertEquals(List.of("11 " + DIGEST + " n4", "12 " + DIGEST + " n4"), copies.added);
    }

    @Test
    void asksForNoMoreCopiesThanThereAreNodesNotGone() {
        repair(List.of("n1"), worker("n1"));

        assertEquals(List.of("1 of [n1], at most 200 after 0"), copies.searches);
    }

    @Test
    void doesNothingWhenEveryNodeIsGone() {
        repair(List.of());

        assertEquals(List.of(), copies.searches);
    }

    @Test
    void theNextPassGoesOnAfterTheLastBookAndStartsOverOnceNoneIsLeft() {
        copies.books = IntStream.rangeClosed(1, RepairDocumentsCommand.MOST_BOOKS_PER_PASS + 1)
                .mapToObj(bookId -> new UnderReplicatedBook(bookId, DIGEST, List.of("n1")))
                .toList();
        RepairDocumentsCommand repair = command(List.of("n1", "n2"), worker("n1"), worker("n2"));

        repair.execute();
        repair.execute();
        repair.execute();

        assertEquals(List.of("2 of [n1, n2], at most 200 after 0", "2 of [n1, n2], at most 200 after 200",
                "2 of [n1, n2], at most 200 after 201", "2 of [n1, n2], at most 200 after 0"), copies.searches);
        assertEquals(RepairDocumentsCommand.MOST_BOOKS_PER_PASS + 1 + RepairDocumentsCommand.MOST_BOOKS_PER_PASS, copies.added.size());
        assertEquals("201 " + DIGEST + " n2", copies.added.get(RepairDocumentsCommand.MOST_BOOKS_PER_PASS));
    }

    private void repair(List<String> nodesNotGone, WorkerAddress... alive) {
        command(nodesNotGone, alive).execute();
    }

    private RepairDocumentsCommand command(List<String> nodesNotGone, WorkerAddress... alive) {
        NodeWorkers workers = new NodeWorkers() {
            @Override
            public List<String> nodesNotGone() {
                return nodesNotGone;
            }

            @Override
            public List<String> aliveNodes() {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<WorkerAddress> aliveWorkers() {
                return List.of(alive);
            }
        };
        return new RepairDocumentsCommand(copies, workers, replicator, (bookId, nodes) -> ORDER.stream().filter(nodes::contains).toList(),
                TWO_COPIES, clock, RECONCILE);
    }

    private static WorkerAddress worker(String node) {
        return new WorkerAddress(node + "-w1", node, node, 7000);
    }

    private static final class Copies implements DocumentCopies {

        private List<UnderReplicatedBook> books;
        private final List<String> searches = new ArrayList<>();
        private final List<String> added = new ArrayList<>();

        Copies(List<UnderReplicatedBook> books) {
            this.books = books;
        }

        @Override
        public List<UnderReplicatedBook> underReplicated(List<String> nodes, int needed, int limit, int afterBookId) {
            searches.add(needed + " of " + nodes + ", at most " + limit + " after " + afterBookId);
            return books.stream().filter(book -> book.bookId() > afterBookId).limit(limit).toList();
        }

        @Override
        public long countUnderReplicated(List<String> nodes, int needed) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean addLocation(int bookId, String sha256, String node) {
            added.add(bookId + " " + sha256 + " " + node);
            return true;
        }
    }

    private static final class Replicator implements DocumentReplicator {

        private final ManualClock clock;
        private final Map<String, ReplicationOutcome> answers = new HashMap<>();
        private final List<String> asked = new ArrayList<>();
        private Duration eachCopyTakes = Duration.ZERO;

        Replicator(ManualClock clock) {
            this.clock = clock;
        }

        @Override
        public ReplicationOutcome replicate(WorkerAddress holder, int bookId, String targetNode, String sha256) {
            String request = holder.workerId() + " -> " + targetNode;
            asked.add(request);
            clock.advance(eachCopyTakes);
            return answers.getOrDefault(request, ReplicationOutcome.COPIED);
        }
    }
}
