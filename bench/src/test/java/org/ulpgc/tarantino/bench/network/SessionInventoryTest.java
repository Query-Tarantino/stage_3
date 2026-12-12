package org.ulpgc.tarantino.bench.network;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SessionInventoryTest {

    private static final List<String> TWO_NODES = List.of("TARANTINO_NODES=n1 n2", "TARANTINO_ADDRESS_n1=10.0.0.11",
            "TARANTINO_ADDRESS_n2=10.0.0.12");

    @Test
    void readsTheNodesInTheirOrderWithTheirAddresses() {
        SessionInventory inventory = SessionInventory.parse(List.of(
                "# written by session.sh start",
                "TARANTINO_NODES=\"n1 n2 n3\"",
                "TARANTINO_ADDRESS_n2=10.0.0.12",
                "TARANTINO_ADDRESS_n1='10.0.0.11'",
                "TARANTINO_INTERFACE_n1=eno1",
                "TARANTINO_ADDRESS_n3 = 10.0.0.13"), Map.of());

        assertEquals(List.of(new SessionInventory.Node("n1", "10.0.0.11", "10.0.0.11"),
                new SessionInventory.Node("n2", "10.0.0.12", "10.0.0.12"),
                new SessionInventory.Node("n3", "10.0.0.13", "10.0.0.13")), inventory.nodes());
    }

    @Test
    void reachesEachNodeAsTheSshUserOfTheEnvironmentBeforeTheOneOfTheFile() {
        List<String> withUser = List.of("TARANTINO_NODES=n1", "TARANTINO_ADDRESS_n1=10.0.0.11", "TARANTINO_SSH_USER=alumno");

        assertEquals("alumno@10.0.0.11", SessionInventory.parse(withUser, Map.of()).nodes().getFirst().sshDestination());
        assertEquals("operator@10.0.0.11", SessionInventory.parse(withUser, Map.of("TARANTINO_SSH_USER", "operator"))
                .nodes().getFirst().sshDestination());
        assertEquals("10.0.0.11", SessionInventory.parse(TWO_NODES, Map.of("TARANTINO_SSH_USER", " ")).nodes().getFirst().sshDestination());
    }

    @Test
    void refusesAnSshUserThatSshWouldReadAsAnOption() {
        assertThrows(IllegalArgumentException.class,
                () -> SessionInventory.parse(TWO_NODES, Map.of("TARANTINO_SSH_USER", "-oProxyCommand=touch")));
    }

    @Test
    void refusesANodeWithoutAnAddress() {
        assertThrows(IllegalArgumentException.class, () -> SessionInventory.parse(List.of(
                "TARANTINO_NODES=n1 n2", "TARANTINO_ADDRESS_n1=10.0.0.11"), Map.of()));
    }

    @Test
    void refusesAFileWithoutItsNodes() {
        assertThrows(IllegalArgumentException.class, () -> SessionInventory.parse(List.of("TARANTINO_ADDRESS_n1=10.0.0.11"), Map.of()));
    }
}
