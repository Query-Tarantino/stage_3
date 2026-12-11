package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.devops.core.adapters.EnvFiles;
import org.ulpgc.tarantino.devops.integrationtest.ports.LabSession;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * {@code TARANTINO_HOME/session.env} and {@code cluster/inventory.env} of the checkout, which
 * {@code integration-test.session-start} writes as {@code session.sh start} wrote them, and {@code bench manifest} reads.
 */
public final class SessionFile implements LabSession {

    public static final String FILE = "session.env";
    private static final String SESSION_ID = "SESSION_ID";
    private static final String DOCKER_ROOTLESS = "DOCKER_ROOTLESS";
    private static final String LAB_NETWORK_RUN_ID = "LAB_NETWORK_RUN_ID";
    private static final String NODES = "TARANTINO_NODES";
    private static final String ADDRESS_PREFIX = "TARANTINO_ADDRESS_";
    private static final String INTERFACE_PREFIX = "TARANTINO_INTERFACE_";

    private final Path file;
    private final Path inventory;

    public SessionFile(Path home, Path cluster) {
        this.file = home.resolve(FILE);
        this.inventory = cluster.resolve("inventory.env");
    }

    @Override
    public Optional<String> sessionId() {
        return value(SESSION_ID);
    }

    @Override
    public Optional<String> labNetworkRunId() {
        return value(LAB_NETWORK_RUN_ID);
    }

    @Override
    public void begin(String sessionId, boolean rootless, List<InventoryNode> nodes) {
        Map<String, String> listed = new LinkedHashMap<>();
        listed.put(NODES, nodes.stream().map(InventoryNode::seat).collect(Collectors.joining(",")));
        nodes.forEach(node -> {
            listed.put(ADDRESS_PREFIX + node.seat(), node.address());
            listed.put(INTERFACE_PREFIX + node.seat(), node.lanInterface());
        });
        EnvFiles.write(inventory, listed);
        Map<String, String> session = new LinkedHashMap<>();
        session.put(SESSION_ID, sessionId);
        session.put(DOCKER_ROOTLESS, rootless ? "yes" : "no");
        EnvFiles.write(file, session);
    }

    @Override
    public void labNetwork(String runId) {
        Map<String, String> session = new LinkedHashMap<>(EnvFiles.read(file));
        session.put(LAB_NETWORK_RUN_ID, runId);
        EnvFiles.write(file, session);
    }

    @Override
    public void end() {
        try {
            Files.deleteIfExists(inventory);
            Files.deleteIfExists(file);
        } catch (IOException undeletable) {
            throw new UncheckedIOException(undeletable);
        }
    }

    private Optional<String> value(String name) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        return Optional.ofNullable(EnvFiles.read(file).get(name)).filter(value -> !value.isBlank());
    }
}
