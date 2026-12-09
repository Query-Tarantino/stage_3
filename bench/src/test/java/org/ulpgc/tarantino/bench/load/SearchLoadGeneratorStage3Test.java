package org.ulpgc.tarantino.bench.load;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.load.LoadRecord.ErrorKind;
import org.ulpgc.tarantino.bench.load.LoadRecord.LoadSummary;
import org.ulpgc.tarantino.bench.run.RunContext;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchLoadGeneratorStage3Test {

    private static final String INDEX_VERSION = "g1-b28-3f2a9c1e";

    @TempDir
    Path tempDir;

    @Test
    void formatsDocumentsPathWithPlusJoinedEncodedWordsAndNoQueryString() {
        assertEquals("/documents/love", LoadRecord.documentsPath("love"));
        assertEquals("/documents/pride+prejudice", LoadRecord.documentsPath("  pride   prejudice  "));
        assertEquals("/documents/ship+captain+sea+voyage", LoadRecord.documentsPath("ship captain sea voyage"));
        assertEquals("/documents/c%C3%A6sar+fa%C3%A7ade", LoadRecord.documentsPath("cæsar façade"));
        assertThrows(IllegalArgumentException.class, () -> LoadRecord.documentsPath("   "));
    }

    @Test
    void escapesCsvFieldsAndRepresentsAbsentValuesConsistently() {
        LoadRecord record = new LoadRecord(
                Instant.parse("2026-12-07T22:30:00Z"),
                "/documents/pride+prejudice",
                200,
                1250L,
                "req-42",
                "n1-w1",
                "n1",
                INDEX_VERSION,
                "n1-w1,n2-w1",
                ErrorKind.NONE);
        assertEquals(
                "2026-12-07T22:30:00Z,/documents/pride+prejudice,200,1250,req-42,n1-w1,n1,g1-b28-3f2a9c1e,\"n1-w1,n2-w1\",none",
                record.toCsvLine());
        assertEquals("\"a\"\"b\"", LoadRecord.csvField("a\"b"));
        assertEquals("", LoadRecord.csvField(null));
        assertEquals("", LoadRecord.csvField(""));

        LoadRecord unanswered = new LoadRecord(
                Instant.parse("2026-12-07T22:30:01Z"),
                "/documents/love",
                null,
                2000000L,
                "",
                "",
                "",
                "",
                "",
                ErrorKind.TIMEOUT);
        assertEquals("2026-12-07T22:30:01Z,/documents/love,,2000000,,,,,,timeout", unanswered.toCsvLine());
    }

    @Test
    void splitsClientsEvenlyAcrossTwoGatewaysTracesExactlyOneInHundredAndCapturesGatewayHeaders() throws Exception {
        AtomicInteger n1Hits = new AtomicInteger();
        AtomicInteger n2Hits = new AtomicInteger();
        AtomicInteger tracedHits = new AtomicInteger();
        List<String> observedPaths = new CopyOnWriteArrayList<>();
        List<String> observedQueries = new CopyOnWriteArrayList<>();

        HttpServer n1 = startGateway("n1-w1", "n1", n1Hits, tracedHits, observedPaths, observedQueries);
        HttpServer n2 = startGateway("n2-w1", "n2", n2Hits, tracedHits, observedPaths, observedQueries);
        try {
            RunContext context = RunContext.of("design-comparison", "abcdef1", tempDir);
            List<String> queries = List.of("pride prejudice", "cæsar");
            SearchLoadGenerator generator = new SearchLoadGenerator(
                    List.of("http://127.0.0.1:" + n1.getAddress().getPort(),
                            "http://127.0.0.1:" + n2.getAddress().getPort()),
                    queries,
                    context,
                    Duration.ofSeconds(5),
                    SearchLoadGenerator.DEFAULT_TRACE_EVERY);

            LoadSummary summary = generator.runFixedRequests(4, 50, "design-grid-config-W4-rep-1-clients-4");

            assertEquals(200L, summary.totalRequests());
            assertEquals(200L, summary.okRequests());
            assertEquals(0L, summary.searchErrors());
            assertEquals(0L, summary.searchTimeouts());
            assertTrue(summary.searchLatencyMaxMicros() >= 0L);
            assertEquals(100, n1Hits.get());
            assertEquals(100, n2Hits.get());
            assertEquals(2, tracedHits.get());
            assertEquals(Set.of("/documents/pride+prejudice", "/documents/c%C3%A6sar"), Set.copyOf(observedPaths));
            assertTrue(observedQueries.isEmpty());

            List<String> lines = readGzipLines(summary.outputFile());
            assertEquals(201, lines.size());
            assertEquals(LoadRecord.CSV_HEADER, lines.getFirst());

            List<String> headerColumns = Arrays.asList(lines.getFirst().split(","));
            int requestIdColumn = headerColumns.indexOf("request_id");
            assertEquals(4, requestIdColumn);

            long rowsWithComputedBy = 0L;
            for (int index = 1; index < lines.size(); index++) {
                List<String> cols = parseCsvLine(lines.get(index));
                assertEquals(10, cols.size());
                assertEquals("200", cols.get(2));
                assertTrue(cols.get(4).startsWith("gw-n1-") || cols.get(4).startsWith("gw-n2-"));
                assertTrue(Set.of("n1-w1", "n2-w1").contains(cols.get(5)));
                assertTrue(Set.of("n1", "n2").contains(cols.get(6)));
                assertEquals(INDEX_VERSION, cols.get(7));
                if (!cols.get(8).isEmpty()) {
                    assertEquals("n1-w1,n2-w1", cols.get(8));
                    rowsWithComputedBy++;
                }
                assertEquals("none", cols.get(9));
            }
            assertEquals(2L, rowsWithComputedBy);

            SearchLatencyTool.TrialMetrics metrics = SearchLatencyTool.readPhaseFile(summary.outputFile());
            assertEquals(200, metrics.okLatenciesMillis().size());
            assertEquals(0L, metrics.errors());
            assertEquals(0L, metrics.timeouts());
            assertEquals(SearchLatencyTool.DONE, SearchLatencyTool.run(List.of(context.runDirectory().toString())));
        } finally {
            n1.stop(0);
            n2.stop(0);
        }
    }

    @Test
    void staggersInitialQueryOffsetPerClientAndWrapsAroundQueryList() throws Exception {
        List<String> observedPaths = new CopyOnWriteArrayList<>();
        HttpServer gw = startGateway("n1-w1", "n1", new AtomicInteger(), new AtomicInteger(), observedPaths, new CopyOnWriteArrayList<>());
        try {
            RunContext context = RunContext.of("staggered-offsets", "abcdef1", tempDir);
            SearchLoadGenerator generator = new SearchLoadGenerator(
                    List.of("http://127.0.0.1:" + gw.getAddress().getPort()),
                    List.of("alpha", "beta", "gamma"),
                    context,
                    Duration.ofSeconds(5),
                    100);

            LoadSummary summary = generator.runFixedRequests(5, 1, "staggered-clients-5");

            assertEquals(5L, summary.totalRequests());
            assertEquals(5L, summary.okRequests());
            assertEquals(Set.of("/documents/alpha", "/documents/beta", "/documents/gamma"), Set.copyOf(observedPaths));
            assertEquals(2L, observedPaths.stream().filter("/documents/alpha"::equals).count());
            assertEquals(2L, observedPaths.stream().filter("/documents/beta"::equals).count());
            assertEquals(1L, observedPaths.stream().filter("/documents/gamma"::equals).count());
        } finally {
            gw.stop(0);
        }
    }

    @Test
    void toleratesAbsentOptionalHeadersOn200Responses() throws Exception {
        HttpServer bare = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        bare.createContext("/documents/", exchange -> {
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        bare.start();
        try {
            RunContext context = RunContext.of("bare-headers", "abcdef1", tempDir);
            SearchLoadGenerator generator = new SearchLoadGenerator(
                    List.of("http://127.0.0.1:" + bare.getAddress().getPort()),
                    List.of("love"),
                    context,
                    Duration.ofSeconds(5),
                    100);

            LoadSummary summary = generator.runFixedRequests(1, 3, "bare-clients-1");

            assertEquals(3L, summary.okRequests());
            assertEquals(0L, summary.searchErrors());
            List<String> lines = readGzipLines(summary.outputFile());
            assertEquals(4, lines.size());
            List<String> cols = parseCsvLine(lines.get(1));
            assertEquals("200", cols.get(2));
            assertEquals("", cols.get(4));
            assertEquals("", cols.get(5));
            assertEquals("", cols.get(6));
            assertEquals("", cols.get(7));
            assertEquals("", cols.get(8));
            assertEquals("none", cols.get(9));
        } finally {
            bare.stop(0);
        }
    }

    @Test
    void classifiesHttp503WithoutRetrying() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        HttpServer unavailable = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        unavailable.createContext("/documents/", exchange -> {
            attempts.incrementAndGet();
            byte[] body = "{\"status\":503,\"code\":\"DEPENDENCY_UNAVAILABLE\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/problem+json");
            exchange.getResponseHeaders().add(LoadRecord.HEADER_REQUEST_ID, "gw-err-1");
            exchange.getResponseHeaders().add(LoadRecord.HEADER_WORKER, "n1-w1");
            exchange.getResponseHeaders().add(LoadRecord.HEADER_NODE, "n1");
            exchange.sendResponseHeaders(503, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        unavailable.start();
        try {
            RunContext context = RunContext.of("http-503", "abcdef1", tempDir);
            SearchLoadGenerator generator = new SearchLoadGenerator(
                    List.of("http://127.0.0.1:" + unavailable.getAddress().getPort()),
                    List.of("love"),
                    context,
                    Duration.ofSeconds(5),
                    100);

            LoadSummary summary = generator.runFixedRequests(1, 3, "err-clients-1");

            assertEquals(3, attempts.get());
            assertEquals(3L, summary.totalRequests());
            assertEquals(0L, summary.okRequests());
            assertEquals(3L, summary.searchErrors());
            assertEquals(0L, summary.searchTimeouts());
            assertEquals(0L, summary.searchLatencyMaxMicros());

            List<String> lines = readGzipLines(summary.outputFile());
            assertEquals(4, lines.size());
            List<String> cols = parseCsvLine(lines.get(1));
            assertEquals("503", cols.get(2));
            assertEquals("gw-err-1", cols.get(4));
            assertEquals("n1-w1", cols.get(5));
            assertEquals("n1", cols.get(6));
            assertEquals("", cols.get(7));
            assertEquals("", cols.get(8));
            assertEquals("http_error", cols.get(9));
        } finally {
            unavailable.stop(0);
        }
    }

    @Test
    void classifiesTimeoutWithoutRetryingOrWritingFakeStatus500() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch handlerEntered = new CountDownLatch(1);
        CountDownLatch releaseHandler = new CountDownLatch(1);
        HttpServer slow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slow.createContext("/documents/", exchange -> {
            attempts.incrementAndGet();
            handlerEntered.countDown();
            try {
                releaseHandler.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        slow.start();
        try {
            RunContext context = RunContext.of("timeout", "abcdef1", tempDir);
            SearchLoadGenerator generator = new SearchLoadGenerator(
                    List.of("http://127.0.0.1:" + slow.getAddress().getPort()),
                    List.of("love"),
                    context,
                    Duration.ofMillis(120),
                    100);

            LoadSummary summary = generator.runFixedRequests(1, 1, "timeout-clients-1");

            assertTrue(handlerEntered.await(5, TimeUnit.SECONDS));
            assertEquals(1, attempts.get());
            assertEquals(1L, summary.totalRequests());
            assertEquals(0L, summary.okRequests());
            assertEquals(0L, summary.searchErrors());
            assertEquals(1L, summary.searchTimeouts());

            List<String> lines = readGzipLines(summary.outputFile());
            assertEquals(2, lines.size());
            List<String> cols = parseCsvLine(lines.get(1));
            assertEquals("", cols.get(2));
            assertEquals("timeout", cols.get(9));
        } finally {
            releaseHandler.countDown();
            slow.stop(0);
        }
    }

    @Test
    void classifiesConnectionFailureWithoutFakeStatus500AndClosesGzipCleanly() throws Exception {
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            unusedPort = socket.getLocalPort();
        }
        RunContext context = RunContext.of("conn-error", "abcdef1", tempDir);
        SearchLoadGenerator generator = new SearchLoadGenerator(
                List.of("http://127.0.0.1:" + unusedPort),
                List.of("love"),
                context,
                Duration.ofSeconds(2),
                100);

        LoadSummary summary = generator.runFixedRequests(1, 2, "conn-clients-1");

        assertEquals(2L, summary.totalRequests());
        assertEquals(0L, summary.okRequests());
        assertEquals(2L, summary.searchErrors());
        assertEquals(0L, summary.searchTimeouts());

        List<String> lines = readGzipLines(summary.outputFile());
        assertEquals(3, lines.size());
        assertEquals(LoadRecord.CSV_HEADER, lines.getFirst());
        List<String> cols = parseCsvLine(lines.get(1));
        assertEquals("", cols.get(2));
        assertEquals("connection_error", cols.get(9));
    }

    @Test
    void cliValidatesArgumentsEnvironmentAndRunsCleanlyWithoutExitingJvm() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer gw = startGateway("n1-w1", "n1", hits, new AtomicInteger(), new CopyOnWriteArrayList<>(), new CopyOnWriteArrayList<>());
        Path queriesFile = tempDir.resolve("queries.txt");
        Files.writeString(queriesFile, "frequent: love\nlong: ship captain\n", StandardCharsets.UTF_8);
        Path runDir = tempDir.resolve("20261207-223000-design-comparison-abcdef1");
        String url = "http://127.0.0.1:" + gw.getAddress().getPort();
        try {
            assertEquals(SearchLoadGenerator.WRONG_USAGE, SearchLoadGenerator.run(List.of(), Map.of()));
            assertEquals(SearchLoadGenerator.WRONG_USAGE,
                    SearchLoadGenerator.run(List.of("ftp://bad", runDir.toString(), "2", "t-1"), Map.of()));
            assertEquals(SearchLoadGenerator.WRONG_USAGE,
                    SearchLoadGenerator.run(List.of(url, runDir.toString(), "-1", "t-1"), Map.of()));
            assertEquals(SearchLoadGenerator.WRONG_USAGE,
                    SearchLoadGenerator.run(List.of(url, runDir.toString(), "2", " "), Map.of()));
            assertEquals(SearchLoadGenerator.WRONG_USAGE,
                    SearchLoadGenerator.run(
                            List.of(url, runDir.toString(), "2", "t-1", queriesFile.toString()),
                            Map.of("TARANTINO_WARMUP_SECONDS", "-1")));
            assertEquals(SearchLoadGenerator.WRONG_USAGE,
                    SearchLoadGenerator.run(
                            List.of(url, runDir.toString(), "2", "t-1", queriesFile.toString()),
                            Map.of("TARANTINO_MEASUREMENT_SECONDS", "0")));
            assertEquals(SearchLoadGenerator.WRONG_USAGE,
                    SearchLoadGenerator.run(
                            List.of(url, runDir.toString(), "2", "t-1", queriesFile.toString()),
                            Map.of("TARANTINO_REQUEST_TIMEOUT_SECONDS", "abc")));
            assertEquals(SearchLoadGenerator.WRONG_USAGE,
                    SearchLoadGenerator.run(
                            List.of(url, runDir.toString(), "2", "t-1", tempDir.resolve("missing.txt").toString()),
                            Map.of()));

            int exitCode = SearchLoadGenerator.run(
                    List.of(url + "," + url, runDir.toString(), "2", "design-local-config-W1-rep-1-clients-2", queriesFile.toString()),
                    Map.of(
                            "TARANTINO_WARMUP_SECONDS", "0",
                            "TARANTINO_MEASUREMENT_SECONDS", "1",
                            "TARANTINO_REQUEST_TIMEOUT_SECONDS", "5"));
            assertEquals(SearchLoadGenerator.DONE, exitCode);
            Path output = runDir.resolve("load").resolve("design-local-config-W1-rep-1-clients-2.csv.gz");
            assertTrue(Files.isRegularFile(output));
            List<String> lines = readGzipLines(output);
            assertTrue(lines.size() > 1);
            assertEquals(LoadRecord.CSV_HEADER, lines.getFirst());
        } finally {
            gw.stop(0);
        }
    }

    private static HttpServer startGateway(
            String workerId,
            String node,
            AtomicInteger hits,
            AtomicInteger tracedHits,
            List<String> observedPaths,
            List<String> observedQueries) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/documents/", exchange -> {
            int seq = hits.incrementAndGet();
            observedPaths.add(exchange.getRequestURI().getRawPath());
            String rawQuery = exchange.getRequestURI().getRawQuery();
            if (rawQuery != null) {
                observedQueries.add(rawQuery);
            }
            boolean traced = LoadRecord.TRACE_VALUE.equals(exchange.getRequestHeaders().getFirst(LoadRecord.HEADER_TRACE));
            if (traced) {
                tracedHits.incrementAndGet();
                exchange.getResponseHeaders().add(LoadRecord.HEADER_COMPUTED_BY, "n1-w1,n2-w1");
            }
            byte[] body = "{\"total\":1}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add(LoadRecord.HEADER_REQUEST_ID, "gw-" + node + "-" + seq);
            exchange.getResponseHeaders().add(LoadRecord.HEADER_WORKER, workerId);
            exchange.getResponseHeaders().add(LoadRecord.HEADER_NODE, node);
            exchange.getResponseHeaders().add(LoadRecord.HEADER_INDEX_VERSION, INDEX_VERSION);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static List<String> readGzipLines(Path gzPath) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(gzPath)), StandardCharsets.UTF_8))) {
            return reader.lines().toList();
        }
    }

    private static List<String> parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int index = 0; index < line.length(); index++) {
            char ch = line.charAt(index);
            if (inQuotes) {
                if (ch == '"') {
                    if (index + 1 < line.length() && line.charAt(index + 1) == '"') {
                        current.append('"');
                        index++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(ch);
                }
            } else if (ch == '"') {
                inQuotes = true;
            } else if (ch == ',') {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        fields.add(current.toString());
        return fields;
    }
}
