package org.ulpgc.tarantino.indexer.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.LocalMapStats;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.hazelcast.TwoMembers;
import org.ulpgc.tarantino.indexer.model.batch.Batch;
import org.ulpgc.tarantino.indexer.model.book.BookMetadata;
import org.ulpgc.tarantino.indexer.model.terms.TermPostings;

import java.io.IOException;
import java.io.Serializable;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GridFootprintTest {

    private static final long BATCHES_BYTES = 4_096;
    private static final Duration WAIT = Duration.ofSeconds(2);
    private static CountDownLatch started;
    private static CountDownLatch release;

    private TwoMembers members;

    @BeforeEach
    void start() throws IOException {
        started = new CountDownLatch(1);
        release = new CountDownLatch(1);
        members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid", "TARANTINO_GRID_BACKUPS", "1",
                "TARANTINO_GRID_EXECUTOR_THREADS", "1"));
        GridIndexWriter writer = new GridIndexWriter(members::first);
        Batch batch = new Batch("6716f0c2a1b2c3d4e5f60718", "claim", 1);
        writer.writeMetadata(1, List.of(new BookMetadata(1342, "Pride and Prejudice", "Jane Austen", List.of("jane", "austen"),
                List.of("en"), List.of("English"), 1998, null)));
        writer.writePostings(batch, IntStream.range(0, 200)
                .mapToObj(term -> new TermPostings("term" + term, List.of(1342), List.of(term + 1)))
                .toList());
    }

    @AfterEach
    void stop() {
        release.countDown();
        members.close();
    }

    @Test
    void addsTheOwnedAndBackupEntriesOfEveryMemberToTheBatches() {
        OptionalLong bytes = footprint().bytes(1);

        long owned = memberStats().mapToLong(LocalMapStats::getOwnedEntryMemoryCost).sum();
        long backups = memberStats().mapToLong(LocalMapStats::getBackupEntryMemoryCost).sum();
        assertTrue(owned > 0);
        assertEquals(owned, backups);
        assertEquals(OptionalLong.of(owned + backups + BATCHES_BYTES), bytes);
    }

    @Test
    void isUnknownWhenAMemberDoesNotAnswerInTime() throws InterruptedException {
        members.first().getExecutorService(GridContracts.EXECUTOR)
                .submitToMember(new BusyExecutorThread(), members.second().getCluster().getLocalMember());
        assertTrue(started.await(WAIT.toMillis(), TimeUnit.MILLISECONDS));

        assertEquals(OptionalLong.empty(), footprint().bytes(1));
    }

    private GridFootprint footprint() {
        return new GridFootprint(members::first, WAIT, generation -> OptionalLong.of(BATCHES_BYTES));
    }

    private Stream<LocalMapStats> memberStats() {
        return Stream.of(members.first(), members.second())
                .flatMap(member -> Stream.of(GridContracts.postings(1), GridContracts.metadata(1)).map(map -> stats(member, map)));
    }

    private static LocalMapStats stats(HazelcastInstance member, String map) {
        return member.getMap(map).getLocalMapStats();
    }

    /** Holds the only thread of a member's {@code tarantino-query} until the test ends. */
    private static final class BusyExecutorThread implements Callable<Boolean>, Serializable {

        @Override
        public Boolean call() throws InterruptedException {
            started.countDown();
            return release.await(Duration.ofMinutes(1).toMillis(), TimeUnit.MILLISECONDS);
        }
    }
}
