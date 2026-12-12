package org.ulpgc.tarantino.bench.manifest;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LinkSpeedTest {

    private static final List<String> ENO1_SPEED = List.of("cat", "/sys/class/net/eno1/speed");

    @Test
    void readsTheSpeedTheKernelReportsForTheInterface() {
        assertEquals(1000, LinkSpeed.of(GitAndDockerStateTest.answering(Map.of(ENO1_SPEED, "1000\n")), "eno1"));
    }

    @Test
    void hasNoSpeedForAnInterfaceThatReportsNone() {
        assertNull(LinkSpeed.of(GitAndDockerStateTest.answering(Map.of(ENO1_SPEED, "-1\n")), "eno1"));
        assertNull(LinkSpeed.of(command -> {
            throw new IllegalStateException("cat exited with 1");
        }, "eno1"));
    }

    @Test
    void asksNothingWhenTheInventoryNamesNoInterface() {
        assertNull(LinkSpeed.of(command -> {
            throw new AssertionError("asked " + command);
        }, null));
    }
}
