package org.ulpgc.tarantino.crawler.commands;

import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.ReplicaLog;

import java.util.List;
import java.util.Optional;

/** A placement with one replica, for the tests that are not about copies: the book stays on this node alone. */
final class OnlyThisNode {

    private OnlyThisNode() {
    }

    static ReplicateDocumentCommand replication(String node) {
        return new ReplicateDocumentCommand(node, 1, List::of, (target, document) -> Optional.empty(),
                new ReplicaLog(new WorkerIdentity(node + "-w1", node)));
    }
}
