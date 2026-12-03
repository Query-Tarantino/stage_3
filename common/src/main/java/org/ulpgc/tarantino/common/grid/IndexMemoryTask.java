package org.ulpgc.tarantino.common.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.core.HazelcastInstanceAware;
import com.hazelcast.map.IMap;
import com.hazelcast.map.LocalMapStats;
import com.hazelcast.nio.ObjectDataInput;
import com.hazelcast.nio.ObjectDataOutput;
import com.hazelcast.nio.serialization.IdentifiedDataSerializable;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.ToLongFunction;

/**
 * Reads, on the member it runs on, the memory the entries of both index maps of a generation take there, owned and as
 * backups (SPEC §4.2). {@code GET /index/status} submits it to every member and adds the results into
 * {@code index_size_mb} (SPEC §6.5).
 */
public final class IndexMemoryTask implements Callable<IndexMemoryResult>, IdentifiedDataSerializable, HazelcastInstanceAware {

    private int generation;
    private transient HazelcastInstance member;

    IndexMemoryTask() {
    }

    public IndexMemoryTask(int generation) {
        this.generation = generation;
    }

    /** Reads only the maps that exist, so it never creates the maps of a generation that is gone or not yet written. */
    @Override
    public IndexMemoryResult call() {
        Set<String> maps = Set.of(GridContracts.postings(generation), GridContracts.metadata(generation));
        List<LocalMapStats> stats = member.getDistributedObjects().stream()
                .filter(object -> object instanceof IMap<?, ?> && maps.contains(object.getName()))
                .map(object -> ((IMap<?, ?>) object).getLocalMapStats())
                .toList();
        return new IndexMemoryResult(MemberIdentity.of(member.getCluster().getLocalMember()),
                total(stats, LocalMapStats::getOwnedEntryMemoryCost), total(stats, LocalMapStats::getBackupEntryMemoryCost));
    }

    @Override
    public void setHazelcastInstance(HazelcastInstance member) {
        this.member = member;
    }

    @Override
    public int getFactoryId() {
        return GridTaskFactory.FACTORY_ID;
    }

    @Override
    public int getClassId() {
        return GridTaskFactory.INDEX_MEMORY_TASK;
    }

    @Override
    public void writeData(ObjectDataOutput out) throws IOException {
        out.writeInt(generation);
    }

    @Override
    public void readData(ObjectDataInput in) throws IOException {
        generation = in.readInt();
    }

    private static long total(List<LocalMapStats> stats, ToLongFunction<LocalMapStats> cost) {
        return stats.stream().mapToLong(cost).sum();
    }
}
