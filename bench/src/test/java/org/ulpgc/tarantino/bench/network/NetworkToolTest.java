package org.ulpgc.tarantino.bench.network;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NetworkToolTest {

    private static final int FAILED = 1;
    private static final int WRONG_USAGE = 2;

    @Test
    void theSurveyTakesOnlyItsRunDirectory() {
        assertEquals(WRONG_USAGE, NetworkTool.survey(List.of()));
        assertEquals(WRONG_USAGE, NetworkTool.survey(List.of("run", "extra")));
    }

    @Test
    void theSurveyFailsWithoutTheInventoryOfASession() {
        assertEquals(FAILED, NetworkTool.survey(List.of("run")));
    }

    @Test
    void findsTheAddressOfTheRouteToAComputer() throws Exception {
        assertEquals("127.0.0.1", NetworkTool.addressOnTheRouteTo("127.0.0.1"));
    }

    @Test
    void theServerTakesOnlyOnePortBetweenOneAnd65535() {
        assertEquals(WRONG_USAGE, NetworkTool.serve(List.of()));
        assertEquals(WRONG_USAGE, NetworkTool.serve(List.of("0")));
        assertEquals(WRONG_USAGE, NetworkTool.serve(List.of("65536")));
        assertEquals(WRONG_USAGE, NetworkTool.serve(List.of("port")));
        assertEquals(WRONG_USAGE, NetworkTool.serve(List.of("7099", "7100")));
    }

    @Test
    void theClientTakesAHostAndAPort() {
        assertEquals(WRONG_USAGE, NetworkTool.measure(List.of("10.0.0.11")));
        assertEquals(WRONG_USAGE, NetworkTool.measure(List.of("10.0.0.11", "-1")));
        assertEquals(WRONG_USAGE, NetworkTool.measure(List.of("10.0.0.11", "7099", "extra")));
    }
}
