package org.ulpgc.tarantino.devops.builds;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CacheFillTest {

    @TempDir
    Path temporary;

    @Test
    void rejectsUnknownSourcesWithTheSupportedChoices() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> CacheFill.fill(temporary.resolve("missing.txt"), temporary.resolve("benchmarks"), 1, 1, "ftp", ignored -> { }));

        assertTrue(failure.getMessage().contains("expected rsync or http"));
    }

    @Test
    void refusesToExhaustCandidatesBeforeMakingRequests() throws Exception {
        Path candidates = temporary.resolve("ids.txt");
        Files.writeString(candidates, "1\n");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> CacheFill.fill(candidates, temporary.resolve("benchmarks"), 2, 1, "http", ignored -> { }));

        assertTrue(failure.getMessage().contains("fewer than 2 candidate books"));
    }

    @Test
    void cachesValidBooksSkips404AndMirrorsTheSameText() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String id = exchange.getRequestURI().getPath().split("/")[1];
            if (id.equals("2")) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                byte[] text = ("*** START OF THE PROJECT GUTENBERG EBOOK BOOK " + id + " ***\nText " + id
                        + "\n*** END OF THE PROJECT GUTENBERG EBOOK BOOK " + id + " ***\n").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, text.length);
                exchange.getResponseBody().write(text);
            }
            exchange.close();
        });
        server.start();
        try {
            Path candidates = temporary.resolve("book_ids.txt");
            Files.writeString(candidates, "1\n2\n3\n");
            Path benchmarks = temporary.resolve("benchmarks");
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/%d/pg%d.txt";

            CacheFill.fill(candidates, benchmarks, 2, 2, "http", url, ignored -> { });

            assertEquals(Files.readString(benchmarks.resolve("cache/1.txt")),
                    Files.readString(benchmarks.resolve("mirror/1/pg1.txt")));
            assertEquals(Files.readString(benchmarks.resolve("cache/3.txt")),
                    Files.readString(benchmarks.resolve("mirror/3/pg3.txt")));
            assertTrue(Files.readString(benchmarks.resolve("cache/skipped.txt")).contains("2"));
            assertFalse(Files.exists(benchmarks.resolve("cache/2.txt")));
            assertFalse(Files.exists(benchmarks.resolve("mirror/2")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void desktopOperationKeepsItsCacheOutsideTheReadOnlyDistribution() {
        Path distribution = temporary.resolve("distribution");
        Path userData = temporary.resolve("user-data/builds/benchmarks");
        ArrayList<String> log = new ArrayList<>();
        var operation = new FillCacheOperation(distribution, userData, Map.of());

        int result = operation.run(List.of(), new org.ulpgc.tarantino.devops.core.ports.OperationOutput() {
            @Override public void line(String text) { log.add(text); }
            @Override public void run(String runId) { }
        });

        assertEquals(1, result);
        assertTrue(Files.isDirectory(userData.resolve("cache")));
        assertFalse(Files.exists(distribution.resolve("benchmarks")));
        assertTrue(log.getLast().contains("book_ids.txt"));
    }
}
