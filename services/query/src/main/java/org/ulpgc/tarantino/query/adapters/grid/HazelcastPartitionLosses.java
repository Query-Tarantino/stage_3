package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import org.ulpgc.tarantino.common.grid.GridPartitionLosses;
import org.ulpgc.tarantino.query.ports.PartitionLosses;

import java.util.function.Supplier;

/** The losses {@code GridEventLog} records on this worker's member (SPEC §11.3); it throws until the member runs. */
public class HazelcastPartitionLosses implements PartitionLosses {

    private final Supplier<HazelcastInstance> member;

    public HazelcastPartitionLosses(Supplier<HazelcastInstance> member) {
        this.member = member;
    }

    @Override
    public boolean any() {
        return losses().any();
    }

    @Override
    public boolean lost(int generation) {
        return losses().lost(generation);
    }

    @Override
    public void forgetBefore(int currentGeneration) {
        losses().forgetBefore(currentGeneration);
    }

    private GridPartitionLosses losses() {
        return GridPartitionLosses.of(member.get());
    }
}
