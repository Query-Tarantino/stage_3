package org.ulpgc.tarantino.crawler.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.ReplicaLog;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.model.book.NodeCopy;
import org.ulpgc.tarantino.crawler.ports.PeerDocuments;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReplicateDocumentCommandTest {

    private static final BookText PRIDE = new BookText(1342, "Title: Pride and Prejudice", "body");
    private static final ReplicaLog LOG = new ReplicaLog(new WorkerIdentity("n1-w1", "n1"));
    private static final List<WorkerAddress> FOUR_NODES = List.of(worker("n1-w1"), worker("n2-w1"), worker("n3-w1"), worker("n4-w1"));

    private final FakePeers peers = new FakePeers();

    @Test
    void copiesTheBookToTheFirstOtherNodeOfItsPlacement() {
        assertEquals(Optional.of(List.of("n1", "n3")), replicate(2, FOUR_NODES).execute(PRIDE));
        assertEquals(List.of("n3-w1"), peers.sentTo);
    }

    @Test
    void replacesANodeThatDoesNotAcknowledgeTheCopyWithTheNextOneOfThePlacement() {
        peers.refusing = Set.of("n3");

        assertEquals(Optional.of(List.of("n1", "n2")), replicate(2, FOUR_NODES).execute(PRIDE));
        assertEquals(List.of("n3-w1", "n2-w1"), peers.sentTo);
    }

    @Test
    void returnsNothingWhenFewerNodesThanNeededAcknowledgeACopy() {
        peers.refusing = Set.of("n2", "n3", "n4");

        assertEquals(Optional.empty(), replicate(2, FOUR_NODES).execute(PRIDE));
        assertEquals(List.of("n3-w1", "n2-w1", "n4-w1"), peers.sentTo);
    }

    @Test
    void keepsCopyingUntilAsManyNodesAsTheReplicasHoldTheBook() {
        assertEquals(Optional.of(List.of("n1", "n3", "n2")), replicate(3, FOUR_NODES).execute(PRIDE));
    }

    @Test
    void needsNoCopyWhenThisIsTheOnlyAliveNode() {
        assertEquals(Optional.of(List.of("n1")), replicate(2, List.of(worker("n1-w1"), worker("n1-w2"))).execute(PRIDE));
        assertEquals(List.of(), peers.sentTo);
    }

    @Test
    void countsThisNodeAsAliveBeforeItsFirstHeartbeat() {
        assertEquals(Optional.of(List.of("n1", "n2")), replicate(2, List.of(worker("n2-w1"))).execute(PRIDE));
    }

    @Test
    void sendsEachCopyToTheFirstAliveWorkerOfTheNode() {
        replicate(2, List.of(worker("n1-w1"), worker("n3-w1"), worker("n3-w2"))).execute(PRIDE);

        assertEquals(List.of("n3-w1"), peers.sentTo);
    }

    private ReplicateDocumentCommand replicate(int replicas, List<WorkerAddress> alive) {
        return new ReplicateDocumentCommand("n1", replicas, () -> alive, peers, LOG);
    }

    private static WorkerAddress worker(String workerId) {
        return new WorkerAddress(workerId, workerId.substring(0, workerId.indexOf('-')), workerId + ".lab", 7000);
    }

    private static final class FakePeers implements PeerDocuments {

        private final List<String> sentTo = new ArrayList<>();
        private Set<String> refusing = Set.of();

        @Override
        public Optional<NodeCopy> send(WorkerAddress target, BookText document) {
            sentTo.add(target.workerId());
            return refusing.contains(target.node())
                    ? Optional.empty()
                    : Optional.of(new NodeCopy(document.bookId(), target.node(), document.sha256(), document.bytes()));
        }
    }
}
