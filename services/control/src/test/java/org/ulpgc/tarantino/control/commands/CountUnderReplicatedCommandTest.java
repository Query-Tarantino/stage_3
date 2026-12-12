package org.ulpgc.tarantino.control.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.control.model.UnderReplicatedBook;
import org.ulpgc.tarantino.control.ports.DocumentCopies;
import org.ulpgc.tarantino.control.ports.NodeWorkers;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CountUnderReplicatedCommandTest {

    private static final int TWO_COPIES = 2;
    private static final long SEVEN_BOOKS = 7;

    private final List<String> asked = new ArrayList<>();

    @Test
    void countsAgainstTheAliveNodesAndTheCopiesTheyCanHold() {
        assertEquals(SEVEN_BOOKS, count(List.of("n1", "n2", "n4")));
        assertEquals(SEVEN_BOOKS, count(List.of("n1")));

        assertEquals(List.of("2 of [n1, n2, n4]", "1 of [n1]"), asked);
    }

    private long count(List<String> aliveNodes) {
        DocumentCopies copies = new DocumentCopies() {
            @Override
            public List<UnderReplicatedBook> underReplicated(List<String> nodes, int needed, int limit, int afterBookId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public long countUnderReplicated(List<String> nodes, int needed) {
                asked.add(needed + " of " + nodes);
                return SEVEN_BOOKS;
            }

            @Override
            public boolean addLocation(int bookId, String sha256, String node) {
                throw new UnsupportedOperationException();
            }
        };
        NodeWorkers workers = new NodeWorkers() {
            @Override
            public List<String> nodesNotGone() {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<String> aliveNodes() {
                return aliveNodes;
            }

            @Override
            public List<WorkerAddress> aliveWorkers() {
                throw new UnsupportedOperationException();
            }
        };
        return new CountUnderReplicatedCommand(copies, workers, TWO_COPIES).execute();
    }
}
