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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Step 8 of the reconciliation (SPEC §5.3): each book on fewer than {@code min(TARANTINO_DOCUMENT_REPLICAS, nodes not
 * gone)} nodes not gone, at most 200 per pass, is copied by a worker of a node that holds it to the first node without
 * it in the order of §4.6, and “Add a location” records the copy. A target whose node has no alive worker answers
 * {@code 400}, and the next node of the order is tried. A holder that cannot serve a copy is not asked again in the same
 * pass, so a worker that heartbeats but hangs costs one timeout per pass, not one per book. A pass stops starting copies
 * once {@code budget} has gone by, so the steps before it run again within {@code TARANTINO_RECONCILE_SECONDS} plus one
 * book, and the next pass goes on after the last book this one reached, starting over from the lowest {@code book_id}
 * once none is left above it, so books past the first 200 are repaired too.
 */
public class RepairDocumentsCommand {

    static final int MOST_BOOKS_PER_PASS = 200;

    private static final Logger LOGGER = LoggerFactory.getLogger(RepairDocumentsCommand.class);

    private final DocumentCopies copies;
    private final NodeWorkers workers;
    private final DocumentReplicator replicator;
    private final PlacementOrder placement;
    private final int documentReplicas;
    private final Clock clock;
    private final Duration budget;
    private static final int BEFORE_EVERY_BOOK = 0;

    private int lastBook = BEFORE_EVERY_BOOK;

    public RepairDocumentsCommand(DocumentCopies copies, NodeWorkers workers, DocumentReplicator replicator,
                                  PlacementOrder placement, int documentReplicas, Clock clock, Duration budget) {
        this.copies = copies;
        this.workers = workers;
        this.replicator = replicator;
        this.placement = placement;
        this.documentReplicas = documentReplicas;
        this.clock = clock;
        this.budget = budget;
    }

    public void execute() {
        List<String> nodes = workers.nodesNotGone();
        if (nodes.isEmpty()) {
            return;
        }
        Instant deadline = clock.instant().plus(budget);
        Map<String, List<WorkerAddress>> aliveByNode = workers.aliveWorkers().stream()
                .collect(Collectors.groupingBy(WorkerAddress::node));
        Set<WorkerAddress> silentHolders = new HashSet<>();
        for (UnderReplicatedBook book : nextPage(nodes, CopiesAsked.on(documentReplicas, nodes))) {
            if (!clock.instant().isBefore(deadline)) {
                return;
            }
            lastBook = book.bookId();
            repair(book, nodes, aliveByNode, silentHolders);
        }
    }

    private List<UnderReplicatedBook> nextPage(List<String> nodes, int needed) {
        List<UnderReplicatedBook> page = copies.underReplicated(nodes, needed, MOST_BOOKS_PER_PASS, lastBook);
        if (!page.isEmpty() || lastBook == BEFORE_EVERY_BOOK) {
            return page;
        }
        lastBook = BEFORE_EVERY_BOOK;
        return copies.underReplicated(nodes, needed, MOST_BOOKS_PER_PASS, lastBook);
    }

    private void repair(UnderReplicatedBook book, List<String> nodes, Map<String, List<WorkerAddress>> aliveByNode,
                        Set<WorkerAddress> silentHolders) {
        List<WorkerAddress> holders = book.locations().stream()
                .filter(nodes::contains)
                .flatMap(node -> aliveByNode.getOrDefault(node, List.of()).stream().limit(1))
                .filter(holder -> !silentHolders.contains(holder))
                .toList();
        List<String> targets = placement.order(book.bookId(), nodes).stream()
                .filter(node -> !book.locations().contains(node))
                .toList();
        for (String target : targets) {
            ReplicationOutcome outcome = copyFromAHolder(holders, book, target, silentHolders);
            if (outcome == ReplicationOutcome.COPIED) {
                record(book, target);
                return;
            }
            if (outcome != ReplicationOutcome.TARGET_WITHOUT_WORKER) {
                return;
            }
        }
    }

    private ReplicationOutcome copyFromAHolder(List<WorkerAddress> holders, UnderReplicatedBook book, String target,
                                               Set<WorkerAddress> silentHolders) {
        for (WorkerAddress holder : holders) {
            ReplicationOutcome outcome = replicator.replicate(holder, book.bookId(), target, book.sha256());
            if (outcome == ReplicationOutcome.COPIED || outcome == ReplicationOutcome.TARGET_WITHOUT_WORKER) {
                return outcome;
            }
            if (outcome == ReplicationOutcome.NO_ANSWER) {
                silentHolders.add(holder);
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
