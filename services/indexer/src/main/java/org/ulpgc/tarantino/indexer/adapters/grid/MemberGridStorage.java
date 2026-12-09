package org.ulpgc.tarantino.indexer.adapters.grid;

import com.hazelcast.cluster.Member;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import com.hazelcast.map.LocalMapStats;
import com.hazelcast.partition.PartitionService;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.MemberIdentity;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.indexer.model.placement.GridStorage;
import org.ulpgc.tarantino.indexer.model.placement.Mebibytes;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

/**
 * Reads, through Hazelcast's public API only, what this worker's member holds of a generation (SPEC §6.8): the members
 * from the cluster, {@code cluster_safe} and the owned partitions from {@code PartitionService}, and the entries and
 * memory of {@code postings-g<n>} and {@code metadata-g<n>} from their {@code LocalMapStats}. It only reads maps that
 * exist, so it never creates the maps of a generation that is gone or not yet written.
 */
public class MemberGridStorage {

    private final Supplier<HazelcastInstance> grid;

    /** {@code grid} gives the worker's member on each use. */
    public MemberGridStorage(Supplier<HazelcastInstance> grid) {
        this.grid = grid;
    }

    public GridStorage read(int generation) {
        HazelcastInstance member = grid.get();
        PartitionService partitions = member.getPartitionService();
        Optional<LocalMapStats> postings = localStats(member, GridContracts.postings(generation));
        Optional<LocalMapStats> metadata = localStats(member, GridContracts.metadata(generation));
        return new GridStorage(memberIds(member), partitions.isClusterSafe(),
                partitionsOwned(partitions, member.getCluster().getLocalMember()),
                count(postings, LocalMapStats::getOwnedEntryCount), count(postings, LocalMapStats::getBackupEntryCount),
                count(metadata, LocalMapStats::getOwnedEntryCount), count(metadata, LocalMapStats::getBackupEntryCount),
                Mebibytes.of(count(postings, LocalMapStats::getOwnedEntryMemoryCost)
                        + count(metadata, LocalMapStats::getOwnedEntryMemoryCost)),
                Mebibytes.of(count(postings, LocalMapStats::getBackupEntryMemoryCost)
                        + count(metadata, LocalMapStats::getBackupEntryMemoryCost)));
    }

    private static List<String> memberIds(HazelcastInstance member) {
        return member.getCluster().getMembers().stream()
                .map(MemberIdentity::of)
                .map(WorkerIdentity::workerId)
                .sorted()
                .toList();
    }

    private static int partitionsOwned(PartitionService partitions, Member localMember) {
        return Math.toIntExact(partitions.getPartitions().stream()
                .filter(partition -> localMember.equals(partition.getOwner()))
                .count());
    }

    private static Optional<LocalMapStats> localStats(HazelcastInstance member, String mapName) {
        return member.getDistributedObjects().stream()
                .filter(object -> object instanceof IMap<?, ?> && mapName.equals(object.getName()))
                .map(object -> ((IMap<?, ?>) object).getLocalMapStats())
                .findFirst();
    }

    private static long count(Optional<LocalMapStats> stats, ToLongFunction<LocalMapStats> value) {
        return stats.map(value::applyAsLong).orElse(0L);
    }
}
