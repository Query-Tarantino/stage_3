package org.ulpgc.tarantino.bench.network;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The nodes of a session as {@code cluster/inventory.env} lists them (SPEC §2.4): {@code TARANTINO_NODES}, the names in
 * order, and {@code TARANTINO_ADDRESS_<node>}, the lab address of each.
 */
public record SessionInventory(List<Node> nodes) {

    public static final Path FILE = Path.of("cluster", "inventory.env");

    private static final String NODES = "TARANTINO_NODES";
    private static final String ADDRESS_PREFIX = "TARANTINO_ADDRESS_";
    private static final String ASSIGNMENT = "=";
    private static final String COMMENT = "#";
    private static final String NAME_SEPARATORS = "[\\s,]+";
    private static final String QUOTES = "^[\"']|[\"']$";

    /** One node of the session, by its name and its lab address. */
    public record Node(String name, String address) {
    }

    public static SessionInventory read(Path file) {
        try {
            return parse(Files.readAllLines(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static SessionInventory parse(List<String> lines) {
        Map<String, String> variables = lines.stream()
                .map(String::strip)
                .filter(line -> line.contains(ASSIGNMENT) && !line.startsWith(COMMENT))
                .collect(Collectors.toMap(line -> line.substring(0, line.indexOf(ASSIGNMENT)).strip(),
                        line -> line.substring(line.indexOf(ASSIGNMENT) + 1).strip().replaceAll(QUOTES, ""),
                        (first, last) -> last));
        String names = required(variables, NODES);
        return new SessionInventory(Arrays.stream(names.split(NAME_SEPARATORS))
                .filter(name -> !name.isEmpty())
                .map(name -> new Node(name, required(variables, ADDRESS_PREFIX + name)))
                .toList());
    }

    private static String required(Map<String, String> variables, String name) {
        String value = variables.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(FILE + " has no " + name);
        }
        return value;
    }
}
