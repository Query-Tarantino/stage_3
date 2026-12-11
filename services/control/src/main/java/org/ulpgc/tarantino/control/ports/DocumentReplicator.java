package org.ulpgc.tarantino.control.ports;

import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.control.model.ReplicationOutcome;

/** {@code POST /internal/documents/{book_id}/replicate} (SPEC §6.8): asks a worker to copy its node's copy to a node. */
public interface DocumentReplicator {

    ReplicationOutcome replicate(WorkerAddress holder, int bookId, String targetNode, String sha256);
}
