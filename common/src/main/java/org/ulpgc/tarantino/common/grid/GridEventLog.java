package org.ulpgc.tarantino.common.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.core.HazelcastInstanceAware;
import com.hazelcast.map.MapPartitionLostEvent;
import com.hazelcast.map.listener.MapPartitionLostListener;
import com.hazelcast.partition.MigrationListener;
import com.hazelcast.partition.MigrationState;
import com.hazelcast.partition.ReplicaMigrationEvent;
import org.ulpgc.tarantino.common.operations.GridLog;

import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Turns Hazelcast's events into the {@code migration} and {@code partition-lost} lines of SPEC §4.8 in design
 * {@code grid}. Every member hears a finished round of partition moves, so only the master, the oldest member, which
 * planned it, writes its line; every member writes its own line when a partition of an index map loses its owner and
 * every backup (SPEC §11.3).
 */
public final class GridEventLog implements MigrationListener, MapPartitionLostListener, HazelcastInstanceAware {

    private static final String LOSS_TRACKER = GridEventLog.class.getName() + ".lostGenerations";
    private final Set<Integer> lost = ConcurrentHashMap.newKeySet();
    private final GridLog log;
    private final BooleanSupplier onMaster;
    private volatile HazelcastInstance member;

    public GridEventLog(GridLog log) {
        this.log = log;
        this.onMaster = this::localMemberIsMaster;
    }

    GridEventLog(GridLog log, BooleanSupplier onMaster) {
        this.log = log;
        this.onMaster = onMaster;
    }

    @Override
    public void setHazelcastInstance(HazelcastInstance member) {
        this.member = member;
        member.getUserContext().put(LOSS_TRACKER, lost);
    }

    @Override
    public void migrationStarted(MigrationState state) {
    }

    @Override
    public void migrationFinished(MigrationState state) {
        if (onMaster.getAsBoolean()) {
            log.migrationFinished(state.getPlannedMigrations(), state.getCompletedMigrations(), state.getTotalElapsedTime());
        }
    }

    @Override
    public void replicaMigrationCompleted(ReplicaMigrationEvent event) {
    }

    @Override
    public void replicaMigrationFailed(ReplicaMigrationEvent event) {
    }

    @Override
    public void partitionLost(MapPartitionLostEvent event) {
        lost.add(GridContracts.generation(event.getName()));
        log.partitionLost(event.getName(), event.getPartitionId());
    }

    public static boolean lostGeneration(HazelcastInstance member, int generation) {
        return member.getUserContext().get(LOSS_TRACKER) instanceof Set<?> generations
                && generations.contains(generation);
    }

    /** Drops loss markers only after the index pointer has advanced beyond their generation. */
    public static void discardOlderLosses(HazelcastInstance member, int currentGeneration) {
        if (member.getUserContext().get(LOSS_TRACKER) instanceof Set<?> generations) {
            generations.removeIf(value -> value instanceof Integer generation && generation < currentGeneration);
        }
    }

    public static boolean hasLostGenerations(HazelcastInstance member) {
        return member.getUserContext().get(LOSS_TRACKER) instanceof Set<?> generations && !generations.isEmpty();
    }

    private boolean localMemberIsMaster() {
        return member != null && member.getCluster().getMembers().iterator().next().localMember();
    }
}
