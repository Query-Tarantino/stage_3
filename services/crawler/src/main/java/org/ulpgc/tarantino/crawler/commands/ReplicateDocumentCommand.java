package org.ulpgc.tarantino.crawler.commands;

import org.ulpgc.tarantino.common.datalake.Placement;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.common.operations.ReplicaLog;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.model.book.NodeCopy;
import org.ulpgc.tarantino.crawler.ports.AliveWorkers;
import org.ulpgc.tarantino.crawler.ports.PeerDocuments;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The placement of a downloaded book (SPEC §4.6): besides this node, it needs copies on
 * {@code min(TARANTINO_DOCUMENT_REPLICAS, alive nodes) − 1} others, the first of {@link Placement#order} that acknowledge
 * one, each sent to the first alive worker of that node. A node that does not acknowledge it is replaced by the next of
 * the order, and each copy acknowledged writes its {@code replica} line (SPEC §4.8).
 */
public class ReplicateDocumentCommand {

    private static final int THIS_NODE = 1;
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final String node;
    private final int replicas;
    private final AliveWorkers workers;
    private final PeerDocuments peers;
    private final ReplicaLog log;

    public ReplicateDocumentCommand(String node, int replicas, AliveWorkers workers, PeerDocuments peers, ReplicaLog log) {
        this.node = node;
        this.replicas = replicas;
        this.workers = workers;
        this.peers = peers;
        this.log = log;
    }

    /** The nodes that hold the book, this node first, or empty if fewer than needed acknowledged a copy. */
    public Optional<List<String>> execute(BookText document) {
        Map<String, WorkerAddress> others = firstAliveWorkerOfEachOtherNode();
        int needed = Math.min(replicas, others.size() + THIS_NODE) - THIS_NODE;
        List<String> copies = Placement.order(document.bookId(), others.keySet()).stream()
                .filter(target -> copy(others.get(target), document).isPresent())
                .limit(needed)
                .toList();
        return copies.size() < needed ? Optional.empty() : Optional.of(Stream.concat(Stream.of(node), copies.stream()).toList());
    }

    private Map<String, WorkerAddress> firstAliveWorkerOfEachOtherNode() {
        return workers.alive().stream()
                .filter(worker -> !worker.node().equals(node))
                .collect(Collectors.toMap(WorkerAddress::node, Function.identity(), (first, next) -> first, LinkedHashMap::new));
    }

    /** Sends one copy to a worker of another node, and writes its {@code replica} line if that node acknowledged it. */
    public Optional<NodeCopy> copy(WorkerAddress target, BookText document) {
        long started = System.nanoTime();
        Optional<NodeCopy> copy = peers.send(target, document);
        copy.ifPresent(acknowledged -> log.write(acknowledged.bookId(), target.node(), acknowledged.bytes(), acknowledged.sha256(),
                (System.nanoTime() - started) / NANOS_PER_MILLI));
        return copy;
    }
}
