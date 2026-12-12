package org.ulpgc.tarantino.bench.manifest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.UncheckedIOException;
import java.util.List;
import java.util.stream.StreamSupport;

/**
 * The Docker version, the resources it gives the containers and whether it runs rootless (SPEC §2.4 and §9), from
 * {@code docker info}.
 */
public record DockerState(String version, String operatingSystem, int cpus, long memoryBytes, boolean rootless) {

    static final List<String> INFO = List.of("docker", "info", "--format", "{{json .}}");

    private static final String ROOTLESS = "name=rootless";

    private static final ObjectMapper MAPPER = TarantinoJson.mapper();

    public static DockerState of(CommandRunner runner) {
        return ofInfo(tree(runner.output(INFO)));
    }

    /** From what {@code docker info --format '{{json .}}'} printed. */
    static DockerState ofInfo(JsonNode info) {
        return new DockerState(info.path("ServerVersion").asText(), info.path("OperatingSystem").asText(),
                info.path("NCPU").asInt(), info.path("MemTotal").asLong(), rootless(info));
    }

    private static boolean rootless(JsonNode info) {
        return StreamSupport.stream(info.path("SecurityOptions").spliterator(), false)
                .anyMatch(option -> option.asText().contains(ROOTLESS));
    }

    static JsonNode tree(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }
}
