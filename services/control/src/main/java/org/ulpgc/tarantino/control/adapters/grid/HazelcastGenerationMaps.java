package org.ulpgc.tarantino.control.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.control.ports.GenerationMaps;

import java.util.function.Supplier;
import java.util.stream.Stream;

/** Destroys the index maps of an old generation through the client of {@code control} (SPEC §4.2 and §5.3). */
public class HazelcastGenerationMaps implements GenerationMaps {

    private final Supplier<HazelcastInstance> hazelcast;

    public HazelcastGenerationMaps(Supplier<HazelcastInstance> hazelcast) {
        this.hazelcast = hazelcast;
    }

    @Override
    public void destroy(int generation) {
        HazelcastInstance instance = hazelcast.get();
        Stream.of(GridContracts.metadata(generation), GridContracts.postings(generation))
                .forEach(map -> instance.getMap(map).destroy());
    }
}
