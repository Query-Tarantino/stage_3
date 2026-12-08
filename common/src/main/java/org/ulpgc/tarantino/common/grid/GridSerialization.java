package org.ulpgc.tarantino.common.grid;

import com.hazelcast.config.SerializationConfig;

/**
 * Registers every type of design {@code grid} (SPEC §4.2) in a member's or a client's serialization: a process without
 * them fails only on the lab, when another member sends it an entry or a task.
 */
public final class GridSerialization {

    private GridSerialization() {
    }

    public static SerializationConfig register(SerializationConfig serialization) {
        serialization.getCompactSerializationConfig()
                .addSerializer(new PostingKeySerializer())
                .addSerializer(new PostingSegmentSerializer())
                .addSerializer(new GridBookMetadataSerializer());
        serialization.addDataSerializableFactory(GridTaskFactory.FACTORY_ID, new GridTaskFactory());
        return serialization;
    }
}
