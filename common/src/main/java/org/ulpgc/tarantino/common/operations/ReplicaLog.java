package org.ulpgc.tarantino.common.operations;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.time.Clock;

/** Writes the {@code replica} line of SPEC §4.8 for each copy of a document another node acknowledged. */
public class ReplicaLog {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReplicaLog.class);

    private final WorkLine workLine;

    public ReplicaLog(WorkerIdentity identity) {
        this(identity, Clock.systemUTC());
    }

    ReplicaLog(WorkerIdentity identity, Clock clock) {
        this.workLine = new WorkLine(identity, clock);
    }

    /** {@code sha256} is the whole digest of the copy, and {@code toNode} the node that acknowledged it. */
    public void write(int bookId, String toNode, long bytes, String sha256, long tookMillis) {
        LOGGER.info(line(bookId, toNode, bytes, sha256, tookMillis));
    }

    String line(int bookId, String toNode, long bytes, String sha256, long tookMillis) {
        return "replica book_id=%d to=%s bytes=%d sha256=%s took_ms=%d %s".formatted(bookId, toNode, bytes, sha256,
                tookMillis, workLine.end());
    }
}
