package org.ulpgc.tarantino.indexer.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import com.hazelcast.map.LocalMapStats;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.hazelcast.TwoMembers;
import org.ulpgc.tarantino.indexer.model.batch.Batch;
import org.ulpgc.tarantino.indexer.model.book.BookMetadata;
import org.ulpgc.tarantino.indexer.model.placement.GridStorage;
import org.ulpgc.tarantino.indexer.model.placement.Mebibytes;
import org.ulpgc.tarantino.indexer.model.terms.TermPostings;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemberGridStorageTest {

    private static final int GENERATION = 1;
    private static final int UNWRITTEN_GENERATION = 2;
    private static final int TERMS = 200;
    private static final Duration SAFE_WITHIN = Duration.ofSeconds(20);
    private static final Duration POLL = Duration.ofMillis(100);

    private TwoMembers members;

    @BeforeEach
    void start() throws IOException {
        members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid", "TARANTINO_GRID_BACKUPS", "1"));
        GridIndexWriter writer = new GridIndexWriter(members::first);
        writer.writeMetadata(GENERATION, List.of(new BookMetadata(1342, "Pride and Prejudice", "Jane Austen",
                List.of("jane", "austen"), List.of("en"), List.of("English"), 1998, null)));
        writer.writePostings(new Batch("6716f0c2a1b2c3d4e5f60718", "claim", GENERATION), IntStream.range(0, TERMS)
                .mapToObj(term -> new TermPostings("term" + term, List.of(1342), List.of(term + 1)))
                .toList());
    }

    @AfterEach
    void stop() {
        members.close();
    }

    @Test
    void eachMemberReportsItsShareOfTheEntriesThePartitionsAndTheMembers() throws InterruptedException {
        awaitEveryBackup();
        GridStorage first = new MemberGridStorage(members::first).read(GENERATION);
        GridStorage second = new MemberGridStorage(members::second).read(GENERATION);

        assertEquals(List.of("n1-w1", "n2-w1"), first.members());
        assertEquals(first.members(), second.members());
        assertEquals(members.first().getPartitionService().getPartitions().size(),
                first.partitionsOwned() + second.partitionsOwned());
        assertEquals(TERMS, first.entriesOwned() + second.entriesOwned());
        assertEquals(TERMS, first.entriesBackup() + second.entriesBackup());
        assertEquals(1, first.metadataOwned() + second.metadataOwned());
        assertEquals(1, first.metadataBackup() + second.metadataBackup());
    }

    @Test
    void reportsTheMemoryOfBothMapsAsTheirLocalStatsGiveIt() throws InterruptedException {
        awaitEveryBackup();
        GridStorage first = new MemberGridStorage(members::first).read(GENERATION);

        assertEquals(Mebibytes.of(memoryCost(LocalMapStats::getOwnedEntryMemoryCost)), first.ownedCostMb());
        assertEquals(Mebibytes.of(memoryCost(LocalMapStats::getBackupEntryMemoryCost)), first.backupCostMb());
    }

    @Test
    void saysTheClusterIsSafeOnceEveryBackupIsInPlace() throws InterruptedException {
        MemberGridStorage storage = new MemberGridStorage(members::first);
        Instant deadline = Instant.now().plus(SAFE_WITHIN);
        while (!storage.read(GENERATION).clusterSafe() && Instant.now().isBefore(deadline)) {
            Thread.sleep(POLL);
        }

        assertTrue(storage.read(GENERATION).clusterSafe());
    }

    @Test
    void readsAGenerationWithoutMapsAsEmptyAndCreatesNone() {
        int objectsBefore = members.first().getDistributedObjects().size();

        GridStorage unwritten = new MemberGridStorage(members::first).read(UNWRITTEN_GENERATION);

        assertEquals(List.of(0L, 0L, 0L, 0L), List.of(unwritten.entriesOwned(), unwritten.entriesBackup(),
                unwritten.metadataOwned(), unwritten.metadataBackup()));
        assertEquals(objectsBefore, members.first().getDistributedObjects().size());
    }

    private void awaitEveryBackup() throws InterruptedException {
        Instant deadline = Instant.now().plus(SAFE_WITHIN);
        while (!members.first().getPartitionService().isClusterSafe() && Instant.now().isBefore(deadline)) {
            Thread.sleep(POLL);
        }
        assertTrue(members.first().getPartitionService().isClusterSafe());
    }

    private long memoryCost(ToLongFunction<LocalMapStats> cost) {
        HazelcastInstance first = members.first();
        return Stream.of(GridContracts.postings(GENERATION), GridContracts.metadata(GENERATION))
                .map(first::<Object, Object>getMap)
                .map(IMap::getLocalMapStats)
                .mapToLong(cost)
                .sum();
    }
}
