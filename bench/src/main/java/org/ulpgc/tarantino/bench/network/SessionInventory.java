package org.ulpgc.tarantino.bench.network;

import org.ulpgc.tarantino.bench.run.EnvFile;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * The nodes of a session as {@code cluster/inventory.env} lists them (SPEC §2.4): {@code TARANTINO_NODES}, the names in
 * order, and {@code TARANTINO_ADDRESS_<node>}, the lab address of each.
 */
public record SessionInventory(List<Node> nodes) {

    public static final Path FILE = Path.of("cluster", "inventory.env");

    private static final String NODES = "TARANTINO_NODES";
    private static final String ADDRESS_PREFIX = "TARANTINO_ADDRESS_";
    private static final String NAME_SEPARATORS = "[\\s,]+";

    /** One node of the session, by its name and its lab address. */
    public record Node(String name, String address) {
    }

    public static SessionInventory read(Path file) {
        return of(EnvFile.read(file));
    }

    static SessionInventory parse(List<String> lines) {
        return of(EnvFile.parse(lines));
    }

    private static SessionInventory of(Map<String, String> variables) {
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
