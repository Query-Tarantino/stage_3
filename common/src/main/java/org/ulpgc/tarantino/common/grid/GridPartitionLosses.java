package org.ulpgc.tarantino.common.grid;

import com.hazelcast.core.HazelcastInstance;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The generations whose {@code postings-g<n>} or {@code metadata-g<n>} lost a partition on this member, kept for as long
 * as the member runs, so a member whose role {@code query} stops and starts again is still degraded (SPEC §11.3).
 */
public final class GridPartitionLosses {

    private static final String USER_CONTEXT_KEY = GridPartitionLosses.class.getName();

    private final Set<Integer> generations = ConcurrentHashMap.newKeySet();

    /** The losses of {@code member}, the same object for every caller of that member. */
    public static GridPartitionLosses of(HazelcastInstance member) {
        return (GridPartitionLosses) member.getUserContext().computeIfAbsent(USER_CONTEXT_KEY, key -> new GridPartitionLosses());
    }

    public void record(int generation) {
        generations.add(generation);
    }

    public boolean lost(int generation) {
        return generations.contains(generation);
    }

    public boolean any() {
        return !generations.isEmpty();
    }

    /** Forgets the generations before {@code currentGeneration}: a member stops being degraded once its state moves on. */
    public void forgetBefore(int currentGeneration) {
        generations.removeIf(generation -> generation < currentGeneration);
    }
}
