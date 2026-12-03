package org.ulpgc.tarantino.common.grid;

import com.hazelcast.map.MapPartitionLostEvent;
import com.hazelcast.partition.MigrationState;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.GridLog;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GridEventLogTest {

    private final List<String> lines = new ArrayList<>();
    private final GridEventLog events = new GridEventLog(new GridLog(new WorkerIdentity("n1-w1", "n1")) {
        @Override
        public void migrationFinished(int planned, int completed, long tookMillis) {
            lines.add("migration " + planned + " " + completed + " " + tookMillis);
        }

        @Override
        public void partitionLost(String map, int partition) {
            lines.add("partition-lost " + map + " " + partition);
        }
    });

    @Test
    void writesTheCountsAndDurationOfAFinishedRoundOfMoves() {
        events.migrationFinished(new FinishedState(90, 90, 1840));

        assertEquals(List.of("migration 90 90 1840"), lines);
    }

    @Test
    void writesTheMapAndPartitionThatWereLost() {
        events.partitionLost(new MapPartitionLostEvent("postings-g1", null, 0, 113));

        assertEquals(List.of("partition-lost postings-g1 113"), lines);
    }

    private record FinishedState(int getPlannedMigrations, int getCompletedMigrations, long getTotalElapsedTime)
            implements MigrationState {

        @Override
        public long getStartTime() {
            return 0;
        }

        @Override
        public int getRemainingMigrations() {
            return getPlannedMigrations - getCompletedMigrations;
        }
    }
}
