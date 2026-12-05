package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.MapPartitionLostEvent;
import com.hazelcast.map.listener.MapPartitionLostListener;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.query.ports.GridHealth;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Tracks Hazelcast membership, cluster safety, partition loss and metadata completeness in design {@code grid}
 * (SPEC §11.3 and §12.2).
 */
public class HazelcastGridHealth implements GridHealth {

    private final Supplier<HazelcastInstance> hazelcast;
    private final Set<Integer> watchedGenerations = ConcurrentHashMap.newKeySet();
    private final Set<Integer> lostGenerations = ConcurrentHashMap.newKeySet();
    private final MapPartitionLostListener listener = this::onPartitionLost;

    public HazelcastGridHealth(Supplier<HazelcastInstance> hazelcast) {
        this.hazelcast = hazelcast;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public boolean joined() {
        try {
            HazelcastInstance member = hazelcast.get();
            return member.getLifecycleService().isRunning()
                    && member.getCluster().getMembers().stream().anyMatch(candidate -> candidate.localMember());
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    @Override
    public boolean clusterSafe() {
        try {
            return hazelcast.get().getPartitionService().isClusterSafe();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    @Override
    public boolean partitionLost(int generation) {
        watch(generation);
        return lostGenerations.contains(generation);
    }

    @Override
    public boolean metadataComplete(int generation, Set<Integer> publishedBookIds) {
        if (publishedBookIds.isEmpty()) {
            return true;
        }
        watch(generation);
        return hazelcast.get().getMap(GridContracts.metadata(generation)).size() >= publishedBookIds.size();
    }

    private void watch(int generation) {
        if (!watchedGenerations.add(generation)) {
            return;
        }
        try {
            HazelcastInstance member = hazelcast.get();
            member.getMap(GridContracts.postings(generation)).addPartitionLostListener(listener);
            member.getMap(GridContracts.metadata(generation)).addPartitionLostListener(listener);
        } catch (RuntimeException unavailable) {
            watchedGenerations.remove(generation);
        }
    }

    private void onPartitionLost(MapPartitionLostEvent event) {
        lostGenerations.add(GridContracts.generation(event.getName()));
    }
}
