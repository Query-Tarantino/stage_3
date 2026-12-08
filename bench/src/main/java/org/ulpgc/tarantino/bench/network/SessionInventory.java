package org.ulpgc.tarantino.bench.network;

import org.ulpgc.tarantino.bench.run.EnvFile;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The nodes of a session as {@code cluster/inventory.env} lists them (SPEC §2.4): {@code TARANTINO_NODES}, the names in
 * order, and {@code TARANTINO_ADDRESS_<node>}, the lab address of each. SSH reaches each node as
 * {@code TARANTINO_SSH_USER} (§4.7), taken from the environment, else from the file, else the current user, as
 * {@code checks} does.
 */
public record SessionInventory(List<Node> nodes) {

    public static final Path FILE = Path.of("cluster", "inventory.env");

    private static final String NODES = "TARANTINO_NODES";
    private static final String ADDRESS_PREFIX = "TARANTINO_ADDRESS_";
    private static final String NAME_SEPARATORS = "[\\s,]+";
    private static final String SSH_USER = "TARANTINO_SSH_USER";
    private static final Pattern USER_NAME = Pattern.compile("[A-Za-z0-9._][A-Za-z0-9._-]*");
    private static final String USER_AT = "@";

    /** One node of the session: its name, its lab address and the destination SSH reaches it at. */
    public record Node(String name, String address, String sshDestination) {
    }

    public static SessionInventory read(Path file, Map<String, String> environment) {
        return of(EnvFile.read(file), environment);
    }

    static SessionInventory parse(List<String> lines, Map<String, String> environment) {
        return of(EnvFile.parse(lines), environment);
    }

    private static SessionInventory of(Map<String, String> variables, Map<String, String> environment) {
        String names = required(variables, NODES);
        Optional<String> sshUser = sshUser(environment).or(() -> sshUser(variables));
        return new SessionInventory(Arrays.stream(names.split(NAME_SEPARATORS))
                .filter(name -> !name.isEmpty())
                .map(name -> node(name, required(variables, ADDRESS_PREFIX + name), sshUser))
                .toList());
    }

    private static Node node(String name, String address, Optional<String> sshUser) {
        return new Node(name, address, sshUser.map(user -> user + USER_AT + address).orElse(address));
    }

    private static Optional<String> sshUser(Map<String, String> variables) {
        Optional<String> user = Optional.ofNullable(variables.get(SSH_USER)).map(String::strip).filter(value -> !value.isEmpty());
        if (user.isPresent() && !USER_NAME.matcher(user.get()).matches()) {
            throw new IllegalArgumentException(SSH_USER + " is not a user name: " + user.get());
        }
        return user;
    }

    private static String required(Map<String, String> variables, String name) {
        String value = variables.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(FILE + " has no " + name);
        }
        return value;
    }
}
