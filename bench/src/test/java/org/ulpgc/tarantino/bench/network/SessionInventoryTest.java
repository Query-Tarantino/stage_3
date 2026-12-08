package org.ulpgc.tarantino.bench.network;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SessionInventoryTest {

    @Test
    void readsTheNodesInTheirOrderWithTheirAddresses() {
        SessionInventory inventory = SessionInventory.parse(List.of(
                "# written by session.sh start",
                "TARANTINO_NODES=\"n1 n2 n3\"",
                "TARANTINO_ADDRESS_n2=10.0.0.12",
                "TARANTINO_ADDRESS_n1='10.0.0.11'",
                "TARANTINO_INTERFACE_n1=eno1",
                "TARANTINO_ADDRESS_n3 = 10.0.0.13"));

        assertEquals(List.of(new SessionInventory.Node("n1", "10.0.0.11"), new SessionInventory.Node("n2", "10.0.0.12"),
                new SessionInventory.Node("n3", "10.0.0.13")), inventory.nodes());
    }

    @Test
    void refusesANodeWithoutAnAddress() {
        assertThrows(IllegalArgumentException.class, () -> SessionInventory.parse(List.of(
                "TARANTINO_NODES=n1 n2", "TARANTINO_ADDRESS_n1=10.0.0.11")));
    }

    @Test
    void refusesAFileWithoutItsNodes() {
        assertThrows(IllegalArgumentException.class, () -> SessionInventory.parse(List.of("TARANTINO_ADDRESS_n1=10.0.0.11")));
    }
}
