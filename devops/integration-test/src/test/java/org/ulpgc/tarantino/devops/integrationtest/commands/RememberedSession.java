package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.integrationtest.ports.LabSession;

import java.util.List;
import java.util.Optional;

/** A session kept in memory, as its files would hold it. */
final class RememberedSession implements LabSession {

    Optional<String> sessionId = Optional.empty();
    Optional<String> labNetworkRunId = Optional.empty();
    boolean rootless;
    List<InventoryNode> nodes = List.of();

    RememberedSession() {
    }

    RememberedSession(String sessionId, String labNetworkRunId) {
        this.sessionId = Optional.of(sessionId);
        this.labNetworkRunId = Optional.of(labNetworkRunId);
    }

    @Override
    public Optional<String> sessionId() {
        return sessionId;
    }

    @Override
    public Optional<String> labNetworkRunId() {
        return labNetworkRunId;
    }

    @Override
    public void begin(String sessionId, boolean rootless, List<InventoryNode> nodes) {
        this.sessionId = Optional.of(sessionId);
        this.labNetworkRunId = Optional.empty();
        this.rootless = rootless;
        this.nodes = nodes;
    }

    @Override
    public void labNetwork(String runId) {
        labNetworkRunId = Optional.of(runId);
    }

    @Override
    public void end() {
        sessionId = Optional.empty();
        labNetworkRunId = Optional.empty();
        nodes = List.of();
    }
}
