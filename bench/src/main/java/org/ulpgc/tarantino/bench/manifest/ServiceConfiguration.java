package org.ulpgc.tarantino.bench.manifest;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * How a service ran (SPEC §9): its replicas, its JVM and flags, and every {@code TARANTINO_*} variable, which include
 * its threads. They come from the containers themselves, so they are the values the run used.
 */
public record ServiceConfiguration(int replicas, String javaVersion, String javaToolOptions, Map<String, String> tarantinoVariables) {

    static final List<String> CONTAINER_IDS = List.of("docker", "compose", "-f", "docker-compose.dev.yml", "ps", "--all", "--quiet");
    static final List<String> NODE_CONTAINER_IDS = List.of("docker", "ps", "--all", "--quiet");
    static final List<String> INSPECT = List.of("docker", "inspect");

    private static final String SERVICE_LABEL = "com.docker.compose.service";
    private static final String JAVA_VERSION = "JAVA_VERSION";
    private static final String JAVA_TOOL_OPTIONS = "JAVA_TOOL_OPTIONS";
    private static final String TARANTINO_PREFIX = "TARANTINO_";
    private static final String ASSIGNMENT = "=";
    private static final String NAME_PREFIX = "/";

    /**
     * Each service of the development stack, {@code docker-compose.dev.yml}, by name, stopped containers included, so a run
     * opened after a crash still records the replica that went down.
     */
    public static Map<String, ServiceConfiguration> ofComposeServices(CommandRunner runner) {
        return ofContainers(runner, CONTAINER_IDS);
    }

    /**
     * The processes of a node of the session (SPEC §9), every container of its Docker, stopped ones included, by its
     * Compose service, or by its name if it has none.
     */
    public static Map<String, ServiceConfiguration> ofNodeContainers(CommandRunner node) {
        return ofContainers(node, NODE_CONTAINER_IDS);
    }

    private static Map<String, ServiceConfiguration> ofContainers(CommandRunner runner, List<String> listContainerIds) {
        List<String> containerIds = runner.output(listContainerIds).lines().filter(line -> !line.isBlank()).toList();
        if (containerIds.isEmpty()) {
            return Map.of();
        }
        return ofInspected(DockerState.tree(runner.output(Stream.concat(INSPECT.stream(), containerIds.stream()).toList())));
    }

    /** The same, from the array {@code docker inspect} printed for every container, as {@code deployment.node-facts} gives it. */
    static Map<String, ServiceConfiguration> ofInspected(JsonNode containers) {
        return StreamSupport.stream(containers.spliterator(), false)
                .collect(Collectors.groupingBy(ServiceConfiguration::service, TreeMap::new,
                        Collectors.collectingAndThen(Collectors.toList(), ServiceConfiguration::of)));
    }

    private static String service(JsonNode container) {
        String composeService = container.path("Config").path("Labels").path(SERVICE_LABEL).asText();
        return composeService.isEmpty() ? container.path("Name").asText().replaceFirst(NAME_PREFIX, "") : composeService;
    }

    private static ServiceConfiguration of(List<JsonNode> replicas) {
        Map<String, String> environment = environment(replicas.getFirst());
        return new ServiceConfiguration(replicas.size(), environment.get(JAVA_VERSION), environment.get(JAVA_TOOL_OPTIONS),
                tarantinoVariables(environment));
    }

    /** The {@code TARANTINO_*} variables of an environment (SPEC §4.7), sorted by name. */
    static Map<String, String> tarantinoVariables(Map<String, String> environment) {
        return environment.entrySet().stream()
                .filter(variable -> variable.getKey().startsWith(TARANTINO_PREFIX))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (first, second) -> first, TreeMap::new));
    }

    private static Map<String, String> environment(JsonNode container) {
        return StreamSupport.stream(container.path("Config").path("Env").spliterator(), false)
                .map(JsonNode::asText)
                .filter(variable -> variable.contains(ASSIGNMENT))
                .collect(Collectors.toMap(variable -> variable.substring(0, variable.indexOf(ASSIGNMENT)),
                        variable -> variable.substring(variable.indexOf(ASSIGNMENT) + 1), (first, second) -> second));
    }
}
