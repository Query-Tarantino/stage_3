package org.ulpgc.tarantino.common.config;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ToolEnvironmentTest {

    @Test
    void aToolReadsTheEnvironmentItsJobGaveItAndOtherwiseTheProcesss() throws Exception {
        Map<String, String> job = Map.of("TARANTINO_PUBLIC_URL", "http://10.0.0.1");

        assertEquals(job, ToolEnvironment.with(job, ToolEnvironment::current));
        assertEquals(System.getenv(), ToolEnvironment.current());
    }
}
