package org.ulpgc.tarantino.common.operations;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.time.Clock;

/**
 * Writes the INFO line of SPEC §4.8 for each batch that becomes searchable on a worker, from which {@code bench}
 * measures index freshness (SPEC §9).
 */
public class SnapshotLog {

    private static final Logger LOGGER = LoggerFactory.getLogger(SnapshotLog.class);

    private final WorkLine workLine;

    public SnapshotLog(WorkerIdentity identity) {
        this(identity, Clock.systemUTC());
    }

    SnapshotLog(WorkerIdentity identity, Clock clock) {
        this.workLine = new WorkLine(identity, clock);
    }

    /** {@code indexVersion} is the state the batch completed, and {@code loadMillis} 0 in design {@code grid}. */
    public void write(String batchId, int generation, String indexVersion, long loadMillis) {
        LOGGER.info(line(batchId, generation, indexVersion, loadMillis));
    }

    String line(String batchId, int generation, String indexVersion, long loadMillis) {
        return "snapshot batch_id=%s generation=%d index_version=%s load_ms=%d %s".formatted(batchId, generation,
                indexVersion, loadMillis, workLine.end());
    }
}
