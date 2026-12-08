package org.ulpgc.tarantino.common.operations;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.time.Clock;

/**
 * Writes the {@code migration} and {@code partition-lost} lines of SPEC §4.8, design {@code grid} only: when Hazelcast
 * finishes moving partitions after a member joins or leaves, and when a partition loses its owner and every backup.
 */
public class GridLog {

    private static final Logger LOGGER = LoggerFactory.getLogger(GridLog.class);
    private static final String FINISHED = "finished";

    private final WorkLine workLine;

    public GridLog(WorkerIdentity identity) {
        this(identity, Clock.systemUTC());
    }

    GridLog(WorkerIdentity identity, Clock clock) {
        this.workLine = new WorkLine(identity, clock);
    }

    public void migrationFinished(int planned, int completed, long tookMillis) {
        LOGGER.info(migrationLine(planned, completed, tookMillis));
    }

    public void partitionLost(String map, int partition) {
        LOGGER.info(partitionLostLine(map, partition));
    }

    String migrationLine(int planned, int completed, long tookMillis) {
        return "migration event=%s planned=%d completed=%d took_ms=%d %s".formatted(FINISHED, planned, completed, tookMillis,
                workLine.end());
    }

    String partitionLostLine(String map, int partition) {
        return "partition-lost map=%s partition=%d %s".formatted(map, partition, workLine.end());
    }
}
