package org.ulpgc.tarantino.control.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.control.model.ReplicationOutcome;
import org.ulpgc.tarantino.control.model.UnderReplicatedBook;
import org.ulpgc.tarantino.control.ports.DocumentCopies;
import org.ulpgc.tarantino.control.ports.DocumentReplicator;
import org.ulpgc.tarantino.control.ports.NodeWorkers;
import org.ulpgc.tarantino.control.ports.PlacementOrder;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Step 8 of the reconciliation (SPEC §5.3): each book on fewer than {@code min(TARANTINO_DOCUMENT_REPLICAS, nodes not
 * gone)} nodes not gone, at most 200 per pass, is copied by a worker of a node that holds it to the first node without
 * it in the order of §4.6, and “Add a location” records the copy. A target whose node has no alive worker answers
 * {@code 400}, and the next node of the order is tried.
 */
public class RepairDocumentsCommand {

    static final int MOST_BOOKS_PER_PASS = 200;

    private static final Logger LOGGER = LoggerFactory.getLogger(RepairDocumentsCommand.class);

    private final DocumentCopies copies;
    private final NodeWorkers workers;
    private final DocumentReplicator replicator;
    private final PlacementOrder placement;
    private final int documentReplicas;

    public RepairDocumentsCommand(DocumentCopies copies, NodeWorkers workers, DocumentReplicator replicator,
                                  PlacementOrder placement, int documentReplicas) {
        this.copies = copies;
        this.workers = workers;
        this.replicator = replicator;
        this.placement = placement;
        this.documentReplicas = documentReplicas;
    }

    public void execute() {
        List<String> nodes = workers.nodesNotGone();
        if (nodes.isEmpty()) {
            return;
        }
        Map<String, List<WorkerAddress>> aliveByNode = workers.aliveWorkers().stream()
                .collect(Collectors.groupingBy(WorkerAddress::node));
        copies.underReplicated(nodes, Math.min(documentReplicas, nodes.size()), MOST_BOOKS_PER_PASS)
                .forEach(book -> repair(book, nodes, aliveByNode));
    }

    private void repair(UnderReplicatedBook book, List<String> nodes, Map<String, List<WorkerAddress>> aliveByNode) {
        List<WorkerAddress> holders = book.locations().stream()
                .filter(nodes::contains)
                .flatMap(node -> aliveByNode.getOrDefault(node, List.of()).stream().limit(1))
                .toList();
        List<String> targets = placement.order(book.bookId(), nodes).stream()
                .filter(node -> !book.locations().contains(node))
                .toList();
        for (String target : targets) {
            ReplicationOutcome outcome = copyFromAHolder(holders, book.bookId(), target);
            if (outcome == ReplicationOutcome.COPIED) {
                record(book, target);
                return;
            }
            if (outcome != ReplicationOutcome.TARGET_WITHOUT_WORKER) {
                return;
            }
        }
    }

    private ReplicationOutcome copyFromAHolder(List<WorkerAddress> holders, int bookId, String target) {
        for (WorkerAddress holder : holders) {
            ReplicationOutcome outcome = replicator.replicate(holder, bookId, target);
            if (outcome != ReplicationOutcome.NOT_HELD) {
                return outcome;
            }
        }
        return ReplicationOutcome.UNAVAILABLE;
    }

    private void record(UnderReplicatedBook book, String target) {
        if (copies.addLocation(book.bookId(), book.sha256(), target)) {
            LOGGER.info("Repaired book {} with a copy on {}", book.bookId(), target);
        }
    }
}
