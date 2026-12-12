package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.network.SessionInventory;
import org.ulpgc.tarantino.devops.integrationtest.ports.LabSession;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class SessionFileTest {

    @TempDir
    Path home;

    @TempDir
    Path cluster;

    @Test
    void writesAnInventoryBenchReadsAndASessionFileUntilTheSessionEnds() throws IOException {
        SessionFile session = new SessionFile(home, cluster);

        session.begin("20261211-083000", false, List.of(new LabSession.InventoryNode("n1", "10.0.0.1", "eth0"),
                new LabSession.InventoryNode("n2", "10.0.0.2", "enp3s0")));
        session.labNetwork("20261211-083005-lab-network-3f2a9c1");

        assertEquals(List.of(new SessionInventory.Node("n1", "10.0.0.1", "10.0.0.1"), new SessionInventory.Node("n2", "10.0.0.2", "10.0.0.2")),
                SessionInventory.read(cluster.resolve("inventory.env"), Map.of()).nodes());
        assertEquals("enp3s0", Files.readAllLines(cluster.resolve("inventory.env")).getLast().split("=")[1]);
        assertEquals(Optional.of("20261211-083000"), session.sessionId());
        assertEquals(Optional.of("20261211-083005-lab-network-3f2a9c1"), session.labNetworkRunId());

        session.end();

        assertEquals(Optional.empty(), session.sessionId());
        assertFalse(Files.exists(cluster.resolve("inventory.env")));
    }
}
