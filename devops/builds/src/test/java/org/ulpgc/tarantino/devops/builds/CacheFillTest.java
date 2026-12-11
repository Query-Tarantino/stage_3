package org.ulpgc.tarantino.devops.builds;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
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
            Files.writeString(candidates, "1\n2\n3\n4\n");
            Path benchmarks = temporary.resolve("benchmarks");
            Path checksums = temporary.resolve("corpus.sha256");
            String book1 = bookText("1");
            String book3 = bookText("3");
            Files.writeString(checksums, "1 " + sha256(book1) + "\n3 " + sha256(book3) + "\n");
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/%d/pg%d.txt";

            CacheFill.fill(candidates, benchmarks, 2, 2, "http", url, checksums, ignored -> { });

            assertEquals(Files.readString(benchmarks.resolve("cache/1.txt")),
                    Files.readString(benchmarks.resolve("mirror/1/pg1.txt")));
            assertEquals(Files.readString(benchmarks.resolve("cache/3.txt")),
                    Files.readString(benchmarks.resolve("mirror/3/pg3.txt")));
            assertTrue(Files.readString(benchmarks.resolve("cache/skipped.txt")).contains("2"));
            assertFalse(Files.exists(benchmarks.resolve("cache/2.txt")));
            assertFalse(Files.exists(benchmarks.resolve("mirror/2")));
            assertFalse(Files.exists(benchmarks.resolve("cache/4.txt")));
            assertFalse(Files.exists(benchmarks.resolve("mirror/4")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void refusesToMirrorBooksThatDifferFromTheCorpusManifest() throws Exception {
        Path candidates = temporary.resolve("book_ids.txt");
        Files.writeString(candidates, "1\n");
        Path cache = temporary.resolve("benchmarks/cache");
        Files.createDirectories(cache);
        Files.writeString(cache.resolve("1.txt"), "cached content");
        Path checksums = temporary.resolve("corpus.sha256");
        Files.writeString(checksums, "1 " + sha256("different content") + "\n");

        java.io.IOException failure = assertThrows(java.io.IOException.class,
                () -> CacheFill.fill(candidates, temporary.resolve("benchmarks"), 1, 1, "http",
                        CacheFill.DEFAULT_MIRROR_URL_TEMPLATE, checksums, ignored -> { }));

        assertTrue(failure.getMessage().contains("differ from"));
        assertFalse(Files.exists(temporary.resolve("benchmarks/mirror/1/pg1.txt")));
    }

    @Test
    void repairsChangedMirrorBooksFromTheManifestPinnedRelease() throws Exception {
        String oldText = bookText("old");
        String canonicalText = bookText("canonical");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mirror/", exchange -> {
            byte[] body = oldText.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/pinned/", exchange -> {
            byte[] body = canonicalText.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            Path candidates = temporary.resolve("book_ids.txt");
            Path checksums = temporary.resolve("corpus.sha256");
            Path benchmarks = temporary.resolve("benchmarks");
            Files.writeString(candidates, "1\n");
            Files.writeString(checksums, "1 " + sha256(canonicalText) + "\n");
            String base = "http://127.0.0.1:" + server.getAddress().getPort();

            CacheFill.fill(candidates, benchmarks, 1, 1, "http", base + "/mirror/%d/pg%d.txt", checksums,
                    base + "/pinned/%s/%s.txt", ignored -> { });

            assertEquals(canonicalText, Files.readString(benchmarks.resolve("cache/1.txt")));
            assertEquals(canonicalText, Files.readString(benchmarks.resolve("mirror/1/pg1.txt")));
        } finally {
            server.stop(0);
        }
    }

    private static String bookText(String id) {
        return "*** START OF THE PROJECT GUTENBERG EBOOK BOOK " + id + " ***\nText " + id
                + "\n*** END OF THE PROJECT GUTENBERG EBOOK BOOK " + id + " ***\n";
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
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
