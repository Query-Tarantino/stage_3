package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.map.IMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.GridPartitionLosses;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;
import org.ulpgc.tarantino.common.operations.GridLog;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The {@code migration} and {@code partition-lost} lines that the members of design {@code grid} write (SPEC §4.8 and §9). */
class GridEventsTest {

    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final Duration SETTLE = Duration.ofSeconds(2);
    private static final Duration POLL_PAUSE = Duration.ofMillis(50);
    private static final PostingSegment SEGMENT = new PostingSegment(new int[]{1342}, new int[]{1});

    private final Collection<String> lines = new CopyOnWriteArrayList<>();
    private TwoMembers members;

    @AfterEach
    void stopMembers() {
        members.close();
    }

    @Test
    void theMemberLeftWritesAndRecordsEachPartitionOfAMapThatLostItsOwnerAndEveryBackup() throws Exception {
        members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid", "TARANTINO_GRID_BACKUPS", "0"), this::recording);
        IMap<PostingKey, PostingSegment> postings = members.first().getMap(GridContracts.postings(1));
        postings.putAll(IntStream.range(0, 500).boxed()
                .collect(Collectors.toMap(term -> new PostingKey("term" + term, "batch"), term -> SEGMENT)));

        members.first().getLifecycleService().terminate();

        assertTrue(within(() -> lines.stream().anyMatch(line -> line.startsWith("partition-lost"))));
        assertEquals(Set.of("partition-lost n2 " + GridContracts.postings(1)), lines.stream()
                .filter(line -> line.startsWith("partition-lost"))
                .collect(Collectors.toSet()));
        assertTrue(GridPartitionLosses.of(members.second()).lost(1));
        assertFalse(GridPartitionLosses.of(members.second()).lost(2));
    }

    @Test
    void onlyTheMasterWritesARoundOfMovesAfterAMemberJoins() throws Exception {
        members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"), this::recording);

        members.joinThird();

        assertTrue(within(() -> !lines.isEmpty()));
        Thread.sleep(SETTLE);
        assertEquals(Set.of("migration n1"), Set.copyOf(lines));
    }

    private GridLog recording(TarantinoConfig worker) {
        return new GridLog(worker.identity()) {
            @Override
            public void migrationFinished(int planned, int completed, long tookMillis) {
                lines.add("migration " + worker.node());
            }

            @Override
            public void partitionLost(String map, int partition) {
                lines.add("partition-lost " + worker.node() + " " + map);
            }
        };
    }

    private static boolean within(BooleanSupplier condition) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (!condition.getAsBoolean() && Instant.now().isBefore(deadline)) {
            Thread.sleep(POLL_PAUSE);
        }
        return condition.getAsBoolean();
    }
}
