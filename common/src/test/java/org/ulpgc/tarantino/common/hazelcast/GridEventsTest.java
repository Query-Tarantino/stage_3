package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.map.IMap;
import com.hazelcast.partition.MigrationListener;
import com.hazelcast.partition.MigrationState;
import com.hazelcast.partition.ReplicaMigrationEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The two Hazelcast events that the grid's {@code migration} and {@code partition-lost} lines rely on (SPEC §9). */
class GridEventsTest {

    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final Duration POLL_PAUSE = Duration.ofMillis(50);
    private static final PostingSegment SEGMENT = new PostingSegment(new int[]{1342}, new int[]{1});

    private TwoMembers members;

    @AfterEach
    void stopMembers() {
        members.close();
    }

    @Test
    void tellsTheMembersLeftWhichPartitionsOfAMapLostTheirOwnerAndEveryBackup() throws Exception {
        members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid", "TARANTINO_GRID_BACKUPS", "0"));
        IMap<PostingKey, PostingSegment> postings = members.first().getMap(GridContracts.postings(1));
        postings.putAll(IntStream.range(0, 500).boxed()
                .collect(Collectors.toMap(term -> new PostingKey("term" + term, "batch"), term -> SEGMENT)));
        Collection<String> lostMaps = new CopyOnWriteArrayList<>();
        members.second().<PostingKey, PostingSegment>getMap(GridContracts.postings(1))
                .addPartitionLostListener(event -> lostMaps.add(event.getName()));

        members.first().getLifecycleService().terminate();

        assertTrue(within(() -> !lostMaps.isEmpty()));
        assertEquals(Set.of(GridContracts.postings(1)), Set.copyOf(lostMaps));
    }

    @Test
    void tellsTheMasterWhenTheMovesAfterAMemberJoinsHaveFinished() throws Exception {
        members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"));
        List<MigrationState> finished = new CopyOnWriteArrayList<>();
        members.first().getPartitionService().addMigrationListener(new FinishedMigrations(finished));

        members.joinThird();

        assertTrue(within(() -> !finished.isEmpty()));
        assertTrue(finished.getFirst().getCompletedMigrations() > 0);
    }

    private static boolean within(BooleanSupplier condition) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (!condition.getAsBoolean() && Instant.now().isBefore(deadline)) {
            Thread.sleep(POLL_PAUSE);
        }
        return condition.getAsBoolean();
    }

    private record FinishedMigrations(List<MigrationState> finished) implements MigrationListener {

        @Override
        public void migrationStarted(MigrationState state) {
        }

        @Override
        public void migrationFinished(MigrationState state) {
            finished.add(state);
        }

        @Override
        public void replicaMigrationCompleted(ReplicaMigrationEvent event) {
        }

        @Override
        public void replicaMigrationFailed(ReplicaMigrationEvent event) {
        }
    }
}
