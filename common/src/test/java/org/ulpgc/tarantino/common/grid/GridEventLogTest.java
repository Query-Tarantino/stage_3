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
    private final GridLog recording = new GridLog(new WorkerIdentity("n1-w1", "n1")) {
        @Override
        public void migrationFinished(int planned, int completed, long tookMillis) {
            lines.add("migration " + planned + " " + completed + " " + tookMillis);
        }

        @Override
        public void partitionLost(String map, int partition) {
            lines.add("partition-lost " + map + " " + partition);
        }
    };

    @Test
    void writesTheCountsAndDurationOfAFinishedRoundOfMovesOnTheMaster() {
        new GridEventLog(recording, () -> true).migrationFinished(new FinishedState(90, 90, 1840));

        assertEquals(List.of("migration 90 90 1840"), lines);
    }

    @Test
    void leavesTheRoundToTheMasterOnAnyOtherMember() {
        new GridEventLog(recording, () -> false).migrationFinished(new FinishedState(90, 90, 1840));

        assertEquals(List.of(), lines);
    }

    @Test
    void writesTheMapAndPartitionThatWereLostOnEveryMember() {
        new GridEventLog(recording, () -> false).partitionLost(new MapPartitionLostEvent("postings-g1", null, 0, 113));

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
