package org.ulpgc.tarantino.checks;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Session node inventory parsed from {@code cluster/inventory.env} (SPEC §2.4 and §4.7), matching the format read
 * by {@code bench network} ({@code TARANTINO_NODES}, {@code TARANTINO_ADDRESS_<node>} and optional {@code TARANTINO_SSH_USER}).
 */
public record NodeInventory(List<Node> nodes, Optional<String> sshUser) {

    public static final Path DEFAULT_FILE = Path.of("cluster", "inventory.env");

    private static final String NODES_KEY = "TARANTINO_NODES";
    private static final String ADDRESS_PREFIX = "TARANTINO_ADDRESS_";
    private static final String ASSIGNMENT = "=";
    private static final String COMMENT = "#";
    private static final String NAME_SEPARATORS = "[\\s,]+";
    private static final String SURROUNDING_QUOTES = "^[\"']|[\"']$";
    private static final String SAFE_TOKEN = "^[A-Za-z0-9._:-]+$";

    public record Node(String name, String address) {
        public Node {
            name = validateSafeToken("node name", name);
            address = validateSafeToken("node address", address);
        }
    }

    public NodeInventory {
        nodes = List.copyOf(nodes);
        sshUser = sshUser == null ? Optional.empty() : sshUser.map(user -> validateSafeToken(ChecksConfig.SSH_USER, user));
    }

    public static Optional<NodeInventory> findDefault() {
        return RepositoryFiles.find("cluster/inventory.env").map(NodeInventory::read);
    }

    public static NodeInventory read(Path file) {
        try {
            return parse(Files.readAllLines(file));
        } catch (IOException exception) {
            throw new UncheckedIOException("Failed to read node inventory from " + file, exception);
        }
    }

    public static NodeInventory parse(List<String> lines) {
        Map<String, String> variables = new LinkedHashMap<>();
        for (String rawLine : lines) {
            String line = rawLine.strip();
            if (line.isEmpty() || line.startsWith(COMMENT) || !line.contains(ASSIGNMENT)) {
                continue;
            }
            int index = line.indexOf(ASSIGNMENT);
            String key = line.substring(0, index).strip();
            String value = line.substring(index + 1).strip().replaceAll(SURROUNDING_QUOTES, "");
            variables.put(key, value);
        }
        String rawNodes = required(variables, NODES_KEY);
        List<Node> parsedNodes = Arrays.stream(rawNodes.split(NAME_SEPARATORS))
                .filter(name -> !name.isEmpty())
                .map(name -> new Node(name, required(variables, ADDRESS_PREFIX + name)))
                .toList();
        if (parsedNodes.isEmpty()) {
            throw new IllegalArgumentException(DEFAULT_FILE + " lists no nodes in " + NODES_KEY);
        }
        String rawUser = variables.get(ChecksConfig.SSH_USER);
        Optional<String> user = (rawUser == null || rawUser.isBlank()) ? Optional.empty() : Optional.of(rawUser.trim());
        return new NodeInventory(parsedNodes, user);
    }

    public Optional<Node> find(String nodeName) {
        return nodes.stream().filter(node -> node.name().equals(nodeName)).findFirst();
    }

    public Node require(String nodeName) {
        return find(nodeName).orElseThrow(
                () -> new IllegalArgumentException("Unknown node in inventory: " + nodeName));
    }

    private static String required(Map<String, String> variables, String key) {
        String value = variables.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(DEFAULT_FILE + " is missing " + key);
        }
        return value;
    }

    private static String validateSafeToken(String label, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " must not be blank");
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("-") || !trimmed.matches(SAFE_TOKEN)) {
            throw new IllegalArgumentException(label + " contains unsafe characters: " + trimmed);
        }
        return trimmed;
    }
}
