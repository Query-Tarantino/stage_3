package org.ulpgc.tarantino.bench;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.load.LoadRecord;
import org.ulpgc.tarantino.bench.load.LoadRecord.LoadSummary;
import org.ulpgc.tarantino.bench.load.SearchLoadGenerator;
import org.ulpgc.tarantino.bench.run.RunContext;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchLoadGeneratorTest {

    private static HttpServer server;
    private static int port;

    @BeforeAll
    static void startServer() throws IOException {
        AtomicInteger sequence = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/documents/", exchange -> {
            byte[] body = "{\"total\":1}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add(LoadRecord.HEADER_REQUEST_ID, "gw-" + sequence.incrementAndGet());
            exchange.getResponseHeaders().add(LoadRecord.HEADER_WORKER, "n1-w1");
            exchange.getResponseHeaders().add(LoadRecord.HEADER_NODE, "n1");
            exchange.getResponseHeaders().add(LoadRecord.HEADER_INDEX_VERSION, "g1-b1-abcdef01");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldCreateRunDirectoriesAndWriteStage3TrialCsvGz(@TempDir Path tempDir)
            throws IOException, InterruptedException {
        RunContext context = RunContext.of("test-bench", "abcdef1", tempDir);
        assertTrue(Files.exists(context.loadDirectory()));
        assertTrue(Files.exists(context.jmhDirectory()));
        assertTrue(Files.exists(context.explainDirectory()));

        List<String> queries = List.of("love", "night", "pride prejudice");
        SearchLoadGenerator generator = new SearchLoadGenerator("http://127.0.0.1:" + port, queries, context);
        LoadSummary summary = generator.run(
                2, Duration.ZERO, Duration.ofMillis(120), "design-local-config-W1-rep-1-clients-2");

        Path gzPath = context.loadDirectory().resolve("design-local-config-W1-rep-1-clients-2.csv.gz");
        assertEquals(gzPath, summary.outputFile());
        assertTrue(Files.exists(gzPath));
        assertFalse(Files.exists(context.loadDirectory().resolve("requests.csv")));
        List<String> lines = readGzipLines(gzPath);
        assertTrue(lines.size() > 1);
        assertEquals(LoadRecord.CSV_HEADER, lines.getFirst());
        assertTrue(lines.get(1).contains(",/documents/"));
        assertTrue(lines.get(1).contains(",200,"));
        assertTrue(lines.get(1).endsWith(",none"));
        assertEquals(lines.size() - 1, summary.totalRequests());
        assertEquals(summary.totalRequests(), summary.okRequests());
        assertEquals(0L, summary.searchErrors());
        assertEquals(0L, summary.searchTimeouts());
    }

    @Test
    void shouldLoadQueriesIgnoringCommentsBlankLinesAndCategoryPrefixes(@TempDir Path tempDir) throws IOException {
        Path queriesFile = tempDir.resolve("queries.txt");
        Files.writeString(queriesFile, "# comment\n\nfrequent: love\nmixed: love pyromaniac\nsimple\n",
                StandardCharsets.UTF_8);

        assertEquals(List.of("love", "love pyromaniac", "simple"), SearchLoadGenerator.loadQueries(queriesFile));
    }

    @Test
    void benchRunDispatchesLoadWithoutTerminatingJvm(@TempDir Path tempDir) throws IOException {
        Path queriesFile = tempDir.resolve("queries.txt");
        Files.writeString(queriesFile, "frequent: love\n", StandardCharsets.UTF_8);

        assertEquals(Bench.WRONG_USAGE, Bench.run(List.of("load")));
        assertEquals(Bench.WRONG_USAGE, Bench.run(List.of("load", "not-a-url", tempDir.toString(), "2", "phase-1")));
        assertEquals(Bench.WRONG_USAGE, Bench.run(List.of(
                "load", "http://127.0.0.1:" + port, tempDir.toString(), "0", "phase-1", queriesFile.toString())));
    }

    private static List<String> readGzipLines(Path gzPath) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(gzPath)), StandardCharsets.UTF_8))) {
            return reader.lines().toList();
        }
    }
}
