package org.ulpgc.tarantino.control.commands;

import org.ulpgc.tarantino.control.ports.DocumentCopies;
import org.ulpgc.tarantino.control.ports.NodeWorkers;

import java.util.List;

/** {@code under_replicated} of {@code GET /control/status} (SPEC §6.5): the books with fewer copies on alive nodes than §4.6 asks. */
public class CountUnderReplicatedCommand {

    private final DocumentCopies copies;
    private final NodeWorkers workers;
    private final int documentReplicas;

    public CountUnderReplicatedCommand(DocumentCopies copies, NodeWorkers workers, int documentReplicas) {
        this.copies = copies;
        this.workers = workers;
        this.documentReplicas = documentReplicas;
    }

    public long execute() {
        List<String> aliveNodes = workers.aliveNodes();
        return copies.countUnderReplicated(aliveNodes, CopiesAsked.on(documentReplicas, aliveNodes));
    }
}
