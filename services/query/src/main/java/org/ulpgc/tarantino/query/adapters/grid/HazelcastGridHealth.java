package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.MapPartitionLostEvent;
import com.hazelcast.map.listener.MapPartitionLostListener;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.GridPartitionLosses;
import org.ulpgc.tarantino.query.ports.GridHealth;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
    private final Map<String, UUID> listenerIds = new ConcurrentHashMap<>();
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
        return lostGenerations.contains(generation)
                || GridPartitionLosses.of(hazelcast.get()).lost(generation);
    }

    /**
     * Lightweight completeness hint for condition 6 of SPEC §12.2: {@code metadata-g<n>} may temporarily also hold
     * {@code WRITING} or {@code ABANDONED} entries until GC, while partition-lost listeners and page reads detect any
     * missing published metadata.
     */
    @Override
    public boolean metadataComplete(int generation, Set<Integer> publishedBookIds) {
        if (publishedBookIds.isEmpty()) {
            return true;
        }
        watch(generation);
        return hazelcast.get().getMap(GridContracts.metadata(generation)).size() >= publishedBookIds.size();
    }

    @Override
    public void close() {
        Map<String, UUID> registered = Map.copyOf(listenerIds);
        listenerIds.clear();
        watchedGenerations.clear();
        lostGenerations.clear();
        if (registered.isEmpty()) {
            return;
        }
        try {
            HazelcastInstance member = hazelcast.get();
            registered.forEach((mapName, listenerId) -> {
                try {
                    member.getMap(mapName).removePartitionLostListener(listenerId);
                } catch (RuntimeException ignored) {
                    return;
                }
            });
        } catch (RuntimeException ignored) {
            return;
        }
    }

    int activeListenerCount() {
        return listenerIds.size();
    }

    private void watch(int generation) {
        if (!watchedGenerations.add(generation)) {
            return;
        }
        String postingsMap = GridContracts.postings(generation);
        String metadataMap = GridContracts.metadata(generation);
        try {
            HazelcastInstance member = hazelcast.get();
            listenerIds.put(postingsMap, member.getMap(postingsMap).addPartitionLostListener(listener));
            listenerIds.put(metadataMap, member.getMap(metadataMap).addPartitionLostListener(listener));
        } catch (RuntimeException unavailable) {
            watchedGenerations.remove(generation);
        }
    }

    private void onPartitionLost(MapPartitionLostEvent event) {
        lostGenerations.add(GridContracts.generation(event.getName()));
    }
}
