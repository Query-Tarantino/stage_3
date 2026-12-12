package org.ulpgc.tarantino.devops.integrationtest.model.session;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.util.Optional;
import java.util.stream.StreamSupport;

/** What the checks of a session read from a node's {@code deployment.node-facts} (SPEC §2.4, §14.7). */
public record NodeDescription(String seat, String cpu, int cores, long memoryBytes, long freeDiskBytes, boolean rootless, Optional<String> lanInterface) {

    private static final String ROOTLESS = "name=rootless";

    public static NodeDescription parse(String seat, String factsJson) {
        JsonNode facts = TarantinoJson.read(factsJson, JsonNode.class);
        boolean rootless = StreamSupport.stream(facts.path("docker_info").path("SecurityOptions").spliterator(), false)
                .anyMatch(option -> option.asText().contains(ROOTLESS));
        Optional<String> lanInterface = Optional.of(facts.path("interface")).filter(JsonNode::isTextual).map(JsonNode::asText);
        return new NodeDescription(seat, facts.path("cpu").asText(), facts.path("cores").asInt(), facts.path("memory_bytes").asLong(),
                facts.path("free_disk_bytes").asLong(), rootless, lanInterface);
    }
}
