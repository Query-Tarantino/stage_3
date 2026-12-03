package org.ulpgc.tarantino.common.grid;

import com.hazelcast.map.MapPartitionLostEvent;
import com.hazelcast.map.listener.MapPartitionLostListener;
import com.hazelcast.partition.MigrationListener;
import com.hazelcast.partition.MigrationState;
import com.hazelcast.partition.ReplicaMigrationEvent;
import org.ulpgc.tarantino.common.operations.GridLog;

/**
 * Turns Hazelcast's events into the {@code migration} and {@code partition-lost} lines of SPEC §4.8 on every member of
 * design {@code grid}: when a round of partition moves finishes, and when a partition of an index map loses its owner
 * and every backup (SPEC §11.3).
 */
public final class GridEventLog implements MigrationListener, MapPartitionLostListener {

    private final GridLog log;

    public GridEventLog(GridLog log) {
        this.log = log;
    }

    @Override
    public void migrationStarted(MigrationState state) {
    }

    @Override
    public void migrationFinished(MigrationState state) {
        log.migrationFinished(state.getPlannedMigrations(), state.getCompletedMigrations(), state.getTotalElapsedTime());
    }

    @Override
    public void replicaMigrationCompleted(ReplicaMigrationEvent event) {
    }

    @Override
    public void replicaMigrationFailed(ReplicaMigrationEvent event) {
    }

    @Override
    public void partitionLost(MapPartitionLostEvent event) {
        log.partitionLost(event.getName(), event.getPartitionId());
    }
}
