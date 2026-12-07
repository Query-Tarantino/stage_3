package org.ulpgc.tarantino.bench.manifest;

import org.ulpgc.tarantino.bench.network.SessionInventory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Where the operator machine keeps its session (SPEC §2.4): {@code cluster/inventory.env} in the clone, which only a
 * lab session writes, and {@code ~/tarantino/session.env}. A run with them is a lab run, and its manifest reads every
 * node of the inventory.
 */
public record LabFiles(Path inventory, Path sessionEnv) {

    static final Path SESSION_ENV = Path.of("tarantino", "session.env");

    /** This operator machine's files, if a lab session wrote its inventory. */
    public static Optional<LabFiles> ofOperator() {
        return Optional.of(new LabFiles(SessionInventory.FILE, Path.of(System.getProperty("user.home")).resolve(SESSION_ENV)))
                .filter(files -> Files.exists(files.inventory()));
    }

    LabSession session() {
        return LabSession.read(sessionEnv, inventory);
    }

    List<NodeManifest> nodes(CommandRunner local) {
        return SessionInventory.read(inventory).nodes().stream().map(node -> NodeManifest.of(node, local)).toList();
    }

    /** The processes each node runs now, by node name. */
    Map<String, Map<String, ServiceConfiguration>> processes(CommandRunner local) {
        return SessionInventory.read(inventory).nodes().stream().collect(Collectors.toMap(SessionInventory.Node::name,
                node -> ServiceConfiguration.ofNodeContainers(new SshCommandRunner(node.address(), local)),
                (first, second) -> first, TreeMap::new));
    }
}
