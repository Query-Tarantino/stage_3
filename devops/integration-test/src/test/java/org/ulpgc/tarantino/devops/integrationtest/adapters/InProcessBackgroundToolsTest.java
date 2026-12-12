package org.ulpgc.tarantino.devops.integrationtest.adapters;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.ports.BackgroundTools;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InProcessBackgroundToolsTest {

    private static final OperationOutput QUIET = new OperationOutput() {
        @Override
        public void line(String text) {
        }

        @Override
        public void run(String runId) {
        }
    };

    @TempDir
    Path run;

    @Test
    void runsHealthWithTheEnvironmentOfItsCallUntilStopped() throws Exception {
        CountDownLatch polled = new CountDownLatch(2);
        HttpServer consul = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        consul.createContext("/v1/health/service/tarantino-query", exchange -> {
            byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
            polled.countDown();
        });
        consul.start();
        try {
            BackgroundTools.Running health = new InProcessBackgroundTools().start(BackgroundTools.HEALTH, List.of(run.toString()),
                    Map.of("TARANTINO_CONSUL", "http://127.0.0.1:" + consul.getAddress().getPort()), QUIET);
            assertTrue(polled.await(5, TimeUnit.SECONDS));

            assertEquals(0, health.stop());
        } finally {
            consul.stop(0);
        }
        assertTrue(Files.readAllLines(run.resolve("health.csv")).size() >= 3);
    }

    @Test
    void givesTheExitOfAToolThatEndedByItselfAndRefusesAnyOtherTool() throws Exception {
        assertEquals(2, new InProcessBackgroundTools().start(BackgroundTools.HEALTH, List.of(), Map.of(), QUIET).stop());
        assertThrows(IllegalArgumentException.class, () -> new InProcessBackgroundTools().start("record", List.of(), Map.of(), QUIET));
    }
}
