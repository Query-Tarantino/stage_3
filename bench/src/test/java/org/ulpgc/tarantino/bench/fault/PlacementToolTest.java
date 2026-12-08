package org.ulpgc.tarantino.bench.fault;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlacementToolTest {

    private static final String PLACEMENT = "{\"worker_id\":\"n1-w1\",\"node\":\"n1\",\"documents\":{\"books\":42}}";

    @TempDir
    Path run;

    private HttpServer cluster;
    private Map<String, String> environment;
    private String gcParameter;

    @BeforeEach
    void start() throws IOException {
        cluster = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        int port = cluster.getAddress().getPort();
        cluster.createContext("/control/workers", exchange -> answer(exchange, "{\"workers\":["
                + worker("n1-w1", true, port) + "," + worker("n3-w1", false, port) + "," + worker("n2-w1", true, port) + "]}"));
        cluster.createContext("/internal/placement", exchange -> {
            gcParameter = exchange.getRequestURI().getQuery();
            answer(exchange, PLACEMENT);
        });
        cluster.start();
        environment = Map.of("TARANTINO_OPERATIONAL_URL", "http://localhost:" + port);
    }

    @AfterEach
    void stop() {
        cluster.stop(0);
    }

    @Test
    void savesThePlacementOfEveryAliveWorkerAfterACollection() throws IOException {
        assertEquals(PlacementTool.DONE, PlacementTool.run(List.of(run.toString(), "baseline"), environment));

        assertEquals("gc=true", gcParameter);
        assertTrue(Files.readString(run.resolve("placement/n1-w1-baseline.json")).contains("\"books\" : 42"));
        assertTrue(Files.isRegularFile(run.resolve("placement/n2-w1-baseline.json")));
        assertFalse(Files.exists(run.resolve("placement/n3-w1-baseline.json")));
    }

    @Test
    void putsTheFilesOfATrialInItsOwnDirectory() {
        assertEquals(PlacementTool.DONE, PlacementTool.run(List.of(run.toString(), "empty", "W4-rep-1"), environment));

        assertTrue(Files.isRegularFile(run.resolve("placement/W4-rep-1/n1-w1-empty.json")));
    }

    @Test
    void refusesAMomentSpecDoesNotName() {
        assertEquals(PlacementTool.WRONG_USAGE, PlacementTool.run(List.of(run.toString(), "after"), environment));
    }

    private static String worker(String workerId, boolean alive, int port) {
        return "{\"worker_id\":\"" + workerId + "\",\"alive\":" + alive + ",\"roles_assigned\":[],\"host\":\"localhost\",\"port\":" + port + "}";
    }

    private static void answer(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream response = exchange.getResponseBody()) {
            response.write(bytes);
        }
    }
}
