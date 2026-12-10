package org.ulpgc.tarantino.bench.trace;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Extracts explicit {@code worker_id -> host:port} endpoint mappings from a run's {@code manifest.json} (SPEC §2.4,
 * §4.7 and §9) for {@link TraceAnalyzer} and {@link RoutingTimeline}.
 *
 * <p>Reads {@code nodes[].processes} via Jackson {@link JsonNode} so both snake_case ({@code tarantino_variables}) and
 * camelCase ({@code tarantinoVariables}) manifest payloads are supported without coupling to {@code NodeManifest}
 * schema evolution. Never guesses missing hosts and fails explicitly on invalid ports or conflicting duplicate
 * {@code worker_id} entries.</p>
 */
public final class ManifestWorkerEndpoints {

    private static final String PROCESS_WORKER = "worker";
    private static final String PROCESS_WORKER_TWO = "worker2";
    private static final int DEFAULT_WORKER_PORT = 7000;
    private static final int DEFAULT_WORKER_TWO_PORT = 7010;
    private static final int MIN_PORT = 1;
    private static final int MAX_PORT = 65535;

    private static final String ENV_WORKER_ID = "TARANTINO_WORKER_ID";
    private static final String ENV_ADVERTISE_HOST = "TARANTINO_ADVERTISE_HOST";
    private static final String ENV_PORT = "TARANTINO_PORT";

    private ManifestWorkerEndpoints() {
    }

    /** Reads {@code manifest.json} from {@code manifestJson} using a default {@link ObjectMapper}. */
    public static Map<String, String> read(Path manifestJson) throws IOException {
        return read(manifestJson, new ObjectMapper());
    }

    /** Reads {@code manifest.json} from {@code manifestJson} using an explicitly provided {@link ObjectMapper}. */
    public static Map<String, String> read(Path manifestJson, ObjectMapper mapper) throws IOException {
        Objects.requireNonNull(manifestJson, "manifestJson must not be null");
        Objects.requireNonNull(mapper, "mapper must not be null");
        return parse(Files.readString(manifestJson), mapper);
    }

    /** Parses raw {@code manifest.json} content into an unmodifiable map of {@code worker_id -> host:port}. */
    public static Map<String, String> parse(String rawJson, ObjectMapper mapper) throws IOException {
        Objects.requireNonNull(rawJson, "rawJson must not be null");
        Objects.requireNonNull(mapper, "mapper must not be null");
        JsonNode root = mapper.readTree(rawJson);
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("manifest.json must contain a JSON object");
        }
        JsonNode nodes = root.get("nodes");
        if (nodes == null || nodes.isNull()) {
            return Map.of();
        }
        if (!nodes.isArray()) {
            throw new IllegalArgumentException("manifest.json field 'nodes' must be an array");
        }

        Map<String, String> endpoints = new TreeMap<>();
        for (JsonNode nodeEntry : nodes) {
            if (!nodeEntry.isObject()) {
                throw new IllegalArgumentException("manifest.json node entry must be a JSON object");
            }
            String nodeName = requireText(nodeEntry, "name", "manifest.json node entry");
            String nodeAddress = optionalText(nodeEntry, "address");
            JsonNode processes = nodeEntry.get("processes");
            if (processes == null || processes.isNull()) {
                continue;
            }
            if (!processes.isObject()) {
                throw new IllegalArgumentException("manifest.json field 'processes' for node '" + nodeName + "' must be an object");
            }
            for (Map.Entry<String, JsonNode> entry : processes.properties()) {
                extractProcessEndpoint(nodeName, nodeAddress, entry.getKey(), entry.getValue(), endpoints);
            }
        }
        return Collections.unmodifiableMap(endpoints);
    }

    private static void extractProcessEndpoint(
            String nodeName,
            String nodeAddress,
            String processName,
            JsonNode processNode,
            Map<String, String> endpoints) {
        if (processNode == null || !processNode.isObject()) {
            throw new IllegalArgumentException(
                    "manifest.json process '" + processName + "' on node '" + nodeName + "' must be an object");
        }
        JsonNode vars = processNode.has("tarantino_variables")
                ? processNode.get("tarantino_variables")
                : processNode.get("tarantinoVariables");
        if (vars != null && !vars.isNull() && !vars.isObject()) {
            throw new IllegalArgumentException(
                    "manifest.json tarantino variables for process '" + processName + "' on node '" + nodeName
                            + "' must be an object");
        }

        String explicitWorkerId = vars == null ? null : optionalText(vars, ENV_WORKER_ID);
        boolean knownWorkerProcess = PROCESS_WORKER.equals(processName) || PROCESS_WORKER_TWO.equals(processName);
        if (explicitWorkerId == null && !knownWorkerProcess) {
            return;
        }

        String workerId = explicitWorkerId != null
                ? explicitWorkerId
                : defaultWorkerId(nodeName, processName);
        String advertiseHost = vars == null ? null : optionalText(vars, ENV_ADVERTISE_HOST);
        String host = advertiseHost != null ? advertiseHost : nodeAddress;
        if (host == null) {
            throw new IllegalArgumentException(
                    "Cannot resolve host for worker '" + workerId + "' on node '" + nodeName
                            + "': neither " + ENV_ADVERTISE_HOST + " nor node address is present");
        }
        if (host.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(
                    "Invalid host '" + host + "' for worker '" + workerId + "' on node '" + nodeName + "'");
        }

        String rawPort = vars == null ? null : optionalText(vars, ENV_PORT);
        int port = rawPort != null
                ? parsePort(rawPort, nodeName, processName)
                : defaultPort(processName);

        String endpoint = host + ":" + port;
        String existing = endpoints.putIfAbsent(workerId, endpoint);
        if (existing != null && !existing.equals(endpoint)) {
            throw new IllegalArgumentException(
                    "Conflicting endpoints for worker '" + workerId + "': '" + existing + "' vs '" + endpoint + "'");
        }
    }

    private static String defaultWorkerId(String nodeName, String processName) {
        return PROCESS_WORKER_TWO.equals(processName) ? nodeName + "-w2" : nodeName + "-w1";
    }

    private static int defaultPort(String processName) {
        return PROCESS_WORKER_TWO.equals(processName) ? DEFAULT_WORKER_TWO_PORT : DEFAULT_WORKER_PORT;
    }

    private static int parsePort(String rawPort, String nodeName, String processName) {
        int port;
        try {
            port = Integer.parseInt(rawPort);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Invalid " + ENV_PORT + " '" + rawPort + "' for process '" + processName
                            + "' on node '" + nodeName + "'", e);
        }
        if (port < MIN_PORT || port > MAX_PORT) {
            throw new IllegalArgumentException(
                    ENV_PORT + " out of range 1..65535 for process '" + processName
                            + "' on node '" + nodeName + "': " + port);
        }
        return port;
    }

    private static String requireText(JsonNode node, String field, String context) {
        String value = optionalText(node, field);
        if (value == null) {
            throw new IllegalArgumentException(context + " is missing a valid '" + field + "'");
        }
        return value;
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException("Field '" + field + "' must be a JSON string");
        }
        String trimmed = value.asText().strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
