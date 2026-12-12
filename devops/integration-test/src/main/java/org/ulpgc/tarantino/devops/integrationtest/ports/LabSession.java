package org.ulpgc.tarantino.devops.integrationtest.ports;

import java.util.List;
import java.util.Optional;

/**
 * The session this operator machine started (SPEC §2.4): {@code session.env}, with its {@code session_id} and its
 * {@code lab-network} run, whose id ends with its commit, and {@code cluster/inventory.env}, its nodes.
 */
public interface LabSession {

    Optional<String> sessionId();

    Optional<String> labNetworkRunId();

    /** Opens it: its id, whether Docker runs rootless and its nodes, before its {@code lab-network} run. */
    void begin(String sessionId, boolean rootless, List<InventoryNode> nodes);

    void labNetwork(String runId);

    /** Ends it: neither file stays, so later runs are not runs of this session. */
    void end();

    /** A node of the inventory: its seat, its LAN address and the interface of that address. */
    record InventoryNode(String seat, String address, String lanInterface) {
    }
}
