package org.ulpgc.tarantino.devops.deployment.adapters;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalNodeFactsTest {

    @TempDir
    Path home;

    private final List<String> commands = new ArrayList<>();

    @Test
    void describesTheComputerItsDockerAndEveryContainerAsOneJsonLine() throws Exception {
        ProcessRunner docker = (command, directory, environment, timeout, lines) -> {
            commands.add(String.join(" ", command));
            switch (command.get(1)) {
                case "info" -> lines.accept("{\"ServerVersion\": \"27.3.1\", \"NCPU\": 8}");
                case "ps" -> List.of("a1", "b2").forEach(lines);
                case "inspect" -> lines.accept("[{\"Name\": \"/mongo\"}, {\"Name\": \"/worker\"}]");
                default -> {
                }
            }
            return 0;
        };

        String described = new LocalNodeFacts(docker, home, Optional::empty).describe();

        JsonNode facts = TarantinoJson.mapper().readTree(described);
        assertEquals(1, described.lines().count());
        assertEquals("27.3.1", facts.path("docker_info").path("ServerVersion").asText());
        assertEquals(List.of("/mongo", "/worker"), facts.path("containers").findValuesAsText("Name"));
        assertEquals(Runtime.getRuntime().availableProcessors(), facts.path("cores").asInt());
        assertTrue(facts.path("memory_bytes").asLong() > 0 && facts.path("free_disk_bytes").asLong() > 0, described);
        assertTrue(facts.path("interface").isNull() && facts.path("link_speed_mbps").isNull(), described);
        assertEquals("docker inspect a1 b2", commands.getLast());
    }

    @Test
    void sendsNoInspectWithoutContainers() throws Exception {
        ProcessRunner docker = (command, directory, environment, timeout, lines) -> {
            commands.add(String.join(" ", command));
            if (command.get(1).equals("info")) {
                lines.accept("{}");
            }
            return 0;
        };

        JsonNode facts = TarantinoJson.mapper().readTree(new LocalNodeFacts(docker, home, Optional::empty).describe());

        assertTrue(facts.path("containers").isArray() && facts.path("containers").isEmpty());
        assertTrue(commands.stream().noneMatch(command -> command.startsWith("docker inspect")), commands.toString());
    }
}
