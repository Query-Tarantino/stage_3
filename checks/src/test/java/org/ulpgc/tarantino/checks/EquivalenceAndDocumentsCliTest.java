package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EquivalenceAndDocumentsCliTest {

    private static final String VERSION = "g1-b28-3f2a9c1e";

    @TempDir
    Path tempDir;

    @Test
    void equivalenceCliPassesWithMultiPagePaginationAcrossWorkersAndGateway() throws Exception {
        List<Integer> manyIds = IntStream.rangeClosed(1, 125).boxed().toList();
        HttpServer worker1 = startQueryWorker("n1-w1", "n1", VERSION, manyIds, 200);
        HttpServer worker2 = startQueryWorker("n2-w1", "n2", VERSION, manyIds, 200);
        HttpServer gateway = startQueryWorker("n1-w1", "n1", VERSION, manyIds, 200);
        HttpServer control = startControlServer(List.of(
                new WorkerRef("n1-w1", "n1", worker1.getAddress().getPort()),
                new WorkerRef("n2-w1", "n2", worker2.getAddress().getPort())), VERSION);

        try {
            Path oracle = tempDir.resolve("expected-queries.json");
            String idsJson = manyIds.stream().map(String::valueOf).collect(Collectors.joining(","));
            Files.writeString(oracle, "{\"queries\":[{\"query\":\"pride\",\"total\":125,\"book_ids\":[" + idsJson + "]}]}");
            Path output = tempDir.resolve("out/equivalence.json");

            int exitCode = Main.run(
                    new String[]{"equivalence", oracle.toString(), "--output", output.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + gateway.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control.getAddress().getPort(),
                            "TARANTINO_REQUEST_TIMEOUT_SECONDS", "5"
                    ));
            assertEquals(Main.EXIT_OK, exitCode);
            JsonNode report = TarantinoJson.mapper().readTree(output.toFile());
            assertTrue(report.get("passed").asBoolean());
            assertEquals(VERSION, report.get("index_version").asText());
            assertEquals(0, report.get("not_ready_workers").size());
            assertEquals(3, report.get("targets").size());
        } finally {
            worker1.stop(0);
            worker2.stop(0);
            gateway.stop(0);
            control.stop(0);
        }
    }

    @Test
    void equivalenceFailsWithInfrastructureErrorWhenIndexStatusIsUnavailableInvalidOrUnreachable() throws Exception {
        HttpServer worker = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        List<WorkerRef> workers = List.of(new WorkerRef("n1-w1", "n1", worker.getAddress().getPort()));
        HttpServer control503 = startControlServer(workers, exchange -> sendJson(
                exchange, 503, "application/problem+json",
                "{\"type\":\"about:blank\",\"title\":\"Service Unavailable\",\"status\":503,\"code\":\"DEPENDENCY_UNAVAILABLE\"}",
                Map.of("Retry-After", "5")));
        HttpServer controlMissingVersion = startControlServer(workers, exchange -> sendJson(
                exchange, 200, "application/json", "{\"status\":\"ok\"}", Map.of()));
        HttpServer controlNullVersion = startControlServer(workers, exchange -> sendJson(
                exchange, 200, "application/json", "{\"index_version\":null}", Map.of()));
        HttpServer controlMalformedVersion = startControlServer(workers, exchange -> sendJson(
                exchange, 200, "application/json", "{\"index_version\":\"not-a-valid-version\"}", Map.of()));
        AtomicInteger invalidJsonAttempts = new AtomicInteger();
        HttpServer controlInvalidJson = startControlServer(workers, exchange -> {
            invalidJsonAttempts.incrementAndGet();
            sendJson(exchange, 200, "application/json", "{not-valid-json", Map.of());
        });
        HttpServer controlConnectionDrop = startControlServer(workers, HttpExchange::close);
        HttpServer controlVersionMismatch = startControlServer(workers, "g2-b30-deadbeef");

        try {
            Path oracle = tempDir.resolve("status-oracle.json");
            Files.writeString(oracle, "{\"pride\":{\"total\":2,\"book_ids\":[1342,84]}}");
            String publicUrl = "http://127.0.0.1:" + worker.getAddress().getPort();

            assertEquivalenceFailure(oracle, tempDir.resolve("out-503.json"), publicUrl, control503,
                    "INFRASTRUCTURE_ERROR", "HTTP 503");
            assertEquivalenceFailure(oracle, tempDir.resolve("out-missing.json"), publicUrl, controlMissingVersion,
                    "INFRASTRUCTURE_ERROR", "missing index_version");
            assertEquivalenceFailure(oracle, tempDir.resolve("out-null.json"), publicUrl, controlNullVersion,
                    "INFRASTRUCTURE_ERROR", "missing index_version");
            assertEquivalenceFailure(oracle, tempDir.resolve("out-malformed.json"), publicUrl, controlMalformedVersion,
                    "INFRASTRUCTURE_ERROR", "malformed index_version");
            assertEquivalenceFailure(oracle, tempDir.resolve("out-invalid-json.json"), publicUrl, controlInvalidJson,
                    "INFRASTRUCTURE_ERROR", "invalid JSON");
            assertEquals(1, invalidJsonAttempts.get());
            assertEquivalenceFailure(oracle, tempDir.resolve("out-io.json"), publicUrl, controlConnectionDrop,
                    "INFRASTRUCTURE_ERROR", "/index/status");
            assertEquivalenceFailure(oracle, tempDir.resolve("out-mismatch.json"), publicUrl, controlVersionMismatch,
                    "FUNCTIONAL_MISMATCH", "g2-b30-deadbeef");
        } finally {
            worker.stop(0);
            control503.stop(0);
            controlMissingVersion.stop(0);
            controlNullVersion.stop(0);
            controlMalformedVersion.stop(0);
            controlInvalidJson.stop(0);
            controlConnectionDrop.stop(0);
            controlVersionMismatch.stop(0);
        }
    }

    @Test
    void equivalenceRetriesTransientOperational503AndConnectionErrorsWithinBudgetHonouringRetryAfter() throws Exception {
        HttpServer worker = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        List<WorkerRef> workers = List.of(new WorkerRef("n1-w1", "n1", worker.getAddress().getPort()));

        AtomicInteger workersAttempts = new AtomicInteger();
        AtomicInteger statusAttempts = new AtomicInteger();
        HttpServer flakyControl = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String workerItem = "{\"worker_id\":\"n1-w1\",\"node\":\"n1\",\"host\":\"127.0.0.1\",\"port\":"
                + worker.getAddress().getPort() + ",\"alive\":true,\"roles_active\":[\"query\"]}";
        flakyControl.createContext("/control/workers", exchange -> {
            if (workersAttempts.incrementAndGet() == 1) {
                sendJson(exchange, 503, "application/problem+json",
                        "{\"type\":\"about:blank\",\"title\":\"Service Unavailable\",\"status\":503,\"code\":\"DEPENDENCY_UNAVAILABLE\"}",
                        Map.of("Retry-After", "2"));
            } else {
                sendJson(exchange, 200, "application/json", "{\"workers\":[" + workerItem + "]}", Map.of());
            }
        });
        flakyControl.createContext("/index/status", exchange -> {
            int attempt = statusAttempts.incrementAndGet();
            if (attempt == 1) {
                sendJson(exchange, 503, "application/problem+json",
                        "{\"type\":\"about:blank\",\"title\":\"Service Unavailable\",\"status\":503,\"code\":\"DEPENDENCY_UNAVAILABLE\"}",
                        Map.of("Retry-After", "3"));
            } else {
                sendJson(exchange, 200, "application/json", "{\"index_version\":\"" + VERSION + "\"}", Map.of());
            }
        });
        flakyControl.start();

        AtomicInteger persistent503Attempts = new AtomicInteger();
        HttpServer persistent503Control = startControlServer(workers, exchange -> {
            persistent503Attempts.incrementAndGet();
            sendJson(exchange, 503, "application/problem+json",
                    "{\"type\":\"about:blank\",\"title\":\"Service Unavailable\",\"status\":503,\"code\":\"DEPENDENCY_UNAVAILABLE\"}",
                    Map.of("Retry-After", "4"));
        });

        try {
            Path oracle = tempDir.resolve("retry-oracle.json");
            Files.writeString(oracle, "{\"queries\":[{\"query\":\"pride\",\"total\":2,\"book_ids\":[1342,84]}]}");
            OpenApiValidator validator = OpenApiValidator.load(RepositoryFiles.require("api/openapi.yaml"));
            AtomicInteger simulatedIoFailures = new AtomicInteger();
            CheckedClient flakyTransportClient = new CheckedClient(validator, Duration.ofSeconds(2), Duration.ofSeconds(5)) {
                @Override
                public Response getRaw(String url) throws IOException, InterruptedException {
                    if (url.endsWith("/index/status") && simulatedIoFailures.incrementAndGet() == 1) {
                        throw new IOException("Connection refused");
                    }
                    return super.getRaw(url);
                }
            };
            CheckedClient client = new CheckedClient(validator, Duration.ofSeconds(2), Duration.ofSeconds(5));
            String publicUrl = "http://127.0.0.1:" + worker.getAddress().getPort();

            AtomicLong virtualClockNanos = new AtomicLong();
            List<Duration> slept = new ArrayList<>();
            WorkerDiscovery retrying = new WorkerDiscovery(
                    flakyTransportClient,
                    "http://127.0.0.1:" + flakyControl.getAddress().getPort(),
                    Duration.ofSeconds(10),
                    Duration.ofMillis(200),
                    virtualClockNanos::get,
                    delay -> {
                        slept.add(delay);
                        virtualClockNanos.addAndGet(delay.toNanos());
                    });
            EquivalenceCommand command = new EquivalenceCommand(flakyTransportClient, publicUrl, retrying);
            EquivalenceCommand.EquivalenceReport recovered = command.run(oracle, tempDir.resolve("retry-ok.json"));
            assertTrue(recovered.passed());
            assertEquals(VERSION, recovered.indexVersion());
            assertEquals(2, workersAttempts.get());
            assertEquals(2, statusAttempts.get());
            assertEquals(List.of(Duration.ofSeconds(2), Duration.ofMillis(200), Duration.ofSeconds(3)), slept);

            AtomicLong persistentClock = new AtomicLong();
            List<Duration> persistentSlept = new ArrayList<>();
            WorkerDiscovery bounded = new WorkerDiscovery(
                    client,
                    "http://127.0.0.1:" + persistent503Control.getAddress().getPort(),
                    Duration.ofSeconds(10),
                    Duration.ofMillis(200),
                    persistentClock::get,
                    delay -> {
                        persistentSlept.add(delay);
                        persistentClock.addAndGet(delay.toNanos());
                    });
            EquivalenceCommand failingCommand = new EquivalenceCommand(client, publicUrl, bounded);
            EquivalenceCommand.EquivalenceReport exhausted = failingCommand.run(oracle, tempDir.resolve("retry-fail.json"));
            assertFalse(exhausted.passed());
            assertEquals(EquivalenceCommand.FailureKind.INFRASTRUCTURE_ERROR, exhausted.failureKind());
            assertEquals(3, persistent503Attempts.get());
            assertEquals(List.of(Duration.ofSeconds(4), Duration.ofSeconds(4)), persistentSlept);
        } finally {
            worker.stop(0);
            flakyControl.stop(0);
            persistent503Control.stop(0);
        }
    }

    @Test
    void equivalenceRecordsAllTargetsQueriesAndNotReadyWorkersOnPartialFailure() throws Exception {
        HttpServer failingWorker = startQueryWorker("n1-w1", "n1", VERSION, List.of(84, 1342), 200);
        HttpServer healthyWorker = startQueryWorker("n2-w1", "n2", VERSION, List.of(1342, 84), 200);
        HttpServer loadingWorker = startNotReadyQueryWorker("n3-w1", "n3", List.of("loading"));
        HttpServer gateway = startQueryWorker("n2-w1", "n2", VERSION, List.of(1342, 84), 200);
        HttpServer control = startControlServer(List.of(
                new WorkerRef("n1-w1", "n1", failingWorker.getAddress().getPort()),
                new WorkerRef("n2-w1", "n2", healthyWorker.getAddress().getPort()),
                new WorkerRef("n3-w1", "n3", loadingWorker.getAddress().getPort())), VERSION);

        try {
            Path oracle = tempDir.resolve("multi-query-oracle.json");
            Files.writeString(oracle,
                    "{\"queries\":["
                            + "{\"query\":\"pride\",\"total\":2,\"book_ids\":[1342,84]},"
                            + "{\"query\":\"whale\",\"total\":2,\"book_ids\":[1342,84]}"
                            + "]}");
            Path output = tempDir.resolve("out-full-diagnostics.json");

            int exitCode = Main.run(
                    new String[]{"equivalence", oracle.toString(), "--output", output.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + gateway.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control.getAddress().getPort(),
                            "TARANTINO_REQUEST_TIMEOUT_SECONDS", "5"
                    ));
            assertEquals(Main.EXIT_FAILED, exitCode);
            JsonNode report = TarantinoJson.mapper().readTree(output.toFile());
            assertFalse(report.get("passed").asBoolean());
            assertEquals("FUNCTIONAL_MISMATCH", report.get("failure_kind").asText());
            assertEquals(3, report.get("targets").size());
            for (JsonNode target : report.get("targets")) {
                assertEquals(2, target.get("queries").size());
            }
            assertFalse(report.get("targets").get(0).get("passed").asBoolean());
            assertTrue(report.get("targets").get(1).get("passed").asBoolean());
            assertTrue(report.get("targets").get(2).get("passed").asBoolean());
            assertEquals("gateway", report.get("targets").get(2).get("target").asText());

            JsonNode notReady = report.get("not_ready_workers");
            assertEquals(1, notReady.size());
            assertEquals("n3-w1", notReady.get(0).get("worker_id").asText());
            assertEquals("n3", notReady.get(0).get("node").asText());
            assertEquals("127.0.0.1", notReady.get(0).get("host").asText());
            assertEquals(loadingWorker.getAddress().getPort(), notReady.get(0).get("port").asInt());
            assertEquals("http://127.0.0.1:" + loadingWorker.getAddress().getPort(), notReady.get(0).get("url").asText());
            assertEquals(503, notReady.get(0).get("readiness_status").asInt());
            assertEquals("not_ready", notReady.get(0).get("readiness_state").asText());
            assertFalse(notReady.get(0).get("participated").asBoolean());
            assertEquals("loading", notReady.get(0).get("reasons").get(0).asText());
        } finally {
            failingWorker.stop(0);
            healthyWorker.stop(0);
            loadingWorker.stop(0);
            gateway.stop(0);
            control.stop(0);
        }
    }

    @Test
    void equivalenceReportsNotReadyWorkersWhenNoQueryWorkerIsReady() throws Exception {
        HttpServer loadingWorker = startNotReadyQueryWorker("n1-w1", "n1", List.of("grid_degraded"));
        HttpServer control = startControlServer(List.of(
                new WorkerRef("n1-w1", "n1", loadingWorker.getAddress().getPort())), VERSION);

        try {
            Path oracle = tempDir.resolve("no-ready-oracle.json");
            Files.writeString(oracle, "{\"pride\":{\"total\":2,\"book_ids\":[1342,84]}}");
            Path output = tempDir.resolve("out-no-ready.json");

            int exitCode = Main.run(
                    new String[]{"equivalence", oracle.toString(), "--output", output.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + loadingWorker.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control.getAddress().getPort(),
                            "TARANTINO_REQUEST_TIMEOUT_SECONDS", "5"
                    ));
            assertEquals(Main.EXIT_INFRASTRUCTURE_ERROR, exitCode);
            JsonNode report = TarantinoJson.mapper().readTree(output.toFile());
            assertFalse(report.get("passed").asBoolean());
            assertEquals("INFRASTRUCTURE_ERROR", report.get("failure_kind").asText());
            assertEquals(1, report.get("not_ready_workers").size());
            assertEquals(503, report.get("not_ready_workers").get(0).get("readiness_status").asInt());
            assertEquals("not_ready", report.get("not_ready_workers").get(0).get("readiness_state").asText());
            assertFalse(report.get("not_ready_workers").get(0).get("participated").asBoolean());
            assertEquals("grid_degraded", report.get("not_ready_workers").get(0).get("reasons").get(0).asText());
        } finally {
            loadingWorker.stop(0);
            control.stop(0);
        }
    }

    @Test
    void equivalenceDifferentiatesFunctionalMismatchAndHttpErrorAndCliUsage() throws Exception {
        HttpServer workerOk = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        HttpServer workerWrongOrder = startQueryWorker("n2-w1", "n2", VERSION, List.of(84, 1342), 200);
        HttpServer worker503 = startQueryWorker("n3-w1", "n3", VERSION, List.of(1342, 84), 503);
        HttpServer controlMismatch = startControlServer(List.of(
                new WorkerRef("n1-w1", "n1", workerOk.getAddress().getPort()),
                new WorkerRef("n2-w1", "n2", workerWrongOrder.getAddress().getPort())), VERSION);
        HttpServer controlHttpError = startControlServer(List.of(
                new WorkerRef("n3-w1", "n3", worker503.getAddress().getPort())), VERSION);

        try {
            Path oracle = tempDir.resolve("oracle.json");
            Files.writeString(oracle, "{\"pride\":{\"total\":2,\"book_ids\":[1342,84]}}");

            Path mismatchOut = tempDir.resolve("mismatch.json");
            int mismatchExit = Main.run(
                    new String[]{"equivalence", oracle.toString(), mismatchOut.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + workerOk.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + controlMismatch.getAddress().getPort()
                    ));
            assertEquals(Main.EXIT_FAILED, mismatchExit);
            JsonNode mismatchReport = TarantinoJson.mapper().readTree(mismatchOut.toFile());
            assertFalse(mismatchReport.get("passed").asBoolean());
            assertEquals("FUNCTIONAL_MISMATCH", mismatchReport.get("failure_kind").asText());

            Path httpOut = tempDir.resolve("http-error.json");
            int httpExit = Main.run(
                    new String[]{"equivalence", oracle.toString(), httpOut.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + worker503.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + controlHttpError.getAddress().getPort()
                    ));
            assertEquals(Main.EXIT_FAILED, httpExit);
            JsonNode httpReport = TarantinoJson.mapper().readTree(httpOut.toFile());
            assertEquals("HTTP_ERROR", httpReport.get("failure_kind").asText());

            assertEquals(Main.EXIT_USAGE, Main.run(new String[]{"equivalence"}, Map.of()));
            assertEquals(Main.EXIT_USAGE, Main.run(new String[]{"equivalence", tempDir.resolve("missing.json").toString()}, Map.of()));
            assertEquals(Main.EXIT_USAGE, Main.run(new String[]{"unknown-cmd"}, Map.of()));
        } finally {
            workerOk.stop(0);
            workerWrongOrder.stop(0);
            worker503.stop(0);
            controlMismatch.stop(0);
            controlHttpError.stop(0);
        }
    }

    @Test
    void documentsReadsGatewayLinesWithTheServiceAndInstantDockerComposeLogsPutBeforeThem() throws Exception {
        Path runDir = tempDir.resolve("run-collected");
        Path gatewayDir = runDir.resolve("gateway");
        Files.createDirectories(gatewayDir);
        try (OutputStream fileOut = Files.newOutputStream(gatewayDir.resolve("n1.log.gz"));
             GZIPOutputStream gzip = new GZIPOutputStream(fileOut)) {
            String collected = "gateway-1  | 2026-12-11T14:48:43.123456789Z routing upstream=query_ready members=10.0.0.1:7000 at=2026-12-11T14:48:43Z gateway=n1\n"
                    + "gateway-1  | 2026-12-11T14:49:01.000000001Z {\"time\":1.0,\"request_id\":\"r1\",\"method\":\"GET\",\"uri\":\"/documents/pride+prejudice\",\"status\":200}\n"
                    + "2026-12-11T14:49:02.000000001Z {\"time\":2.0,\"request_id\":\"r2\",\"method\":\"GET\",\"uri\":\"/documents/whale\",\"status\":200}\n";
            gzip.write(collected.getBytes(StandardCharsets.UTF_8));
        }

        assertEquals(List.of("/documents/pride+prejudice", "/documents/whale"), DocumentsCommand.extractDocumentPaths(runDir));
    }

    @Test
    void documentsCliExtractsGzipAndPlainGatewayLogsAndVerifiesEquality() throws Exception {
        Path runDir = tempDir.resolve("run-course-client");
        Path gatewayDir = runDir.resolve("gateway");
        Files.createDirectories(gatewayDir);
        Files.writeString(gatewayDir.resolve("n1.log"),
                "routing upstream=query_ready members=127.0.0.1:7000 at=2026-11-21T10:00:00Z gateway=n1\n"
                        + "{\"time\":1.0,\"request_id\":\"r1\",\"method\":\"GET\",\"uri\":\"/documents/pride+prejudice?ignored=1\",\"status\":200}\n"
                        + "{\"time\":2.0,\"request_id\":\"r2\",\"method\":\"GET\",\"uri\":\"/search?q=other\",\"status\":200}\n");
        try (OutputStream fileOut = Files.newOutputStream(gatewayDir.resolve("n2.log.gz"));
             GZIPOutputStream gzip = new GZIPOutputStream(fileOut)) {
            String gzContent = "{\"time\":3.0,\"request_id\":\"r3\",\"method\":\"GET\",\"uri\":\"/documents/pride\",\"status\":200}\n"
                    + "{\"time\":4.0,\"request_id\":\"r4\",\"method\":\"GET\",\"uri\":\"/documents/pride+prejudice\",\"status\":200}\n";
            gzip.write(gzContent.getBytes(StandardCharsets.UTF_8));
        }

        List<String> extracted = DocumentsCommand.extractDocumentPaths(runDir);
        assertEquals(List.of("/documents/pride", "/documents/pride+prejudice"), extracted);

        HttpServer worker = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        HttpServer gateway = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        HttpServer control = startControlServer(List.of(new WorkerRef("n1-w1", "n1", worker.getAddress().getPort())), VERSION);
        try {
            int exitCode = Main.run(
                    new String[]{"documents", runDir.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + gateway.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control.getAddress().getPort()
                    ));
            assertEquals(Main.EXIT_OK, exitCode);
            JsonNode report = TarantinoJson.mapper().readTree(runDir.resolve("documents.json").toFile());
            assertTrue(report.get("passed").asBoolean());
            assertEquals(2, report.get("paths_checked").asInt());

            assertEquals(Main.EXIT_USAGE, Main.run(new String[]{"documents"}, Map.of()));
            assertEquals(Main.EXIT_USAGE, Main.run(new String[]{"documents", tempDir.resolve("no-such-run").toString()}, Map.of()));

            Path emptyRun = tempDir.resolve("empty-run");
            Files.createDirectories(emptyRun.resolve("gateway"));
            Files.writeString(emptyRun.resolve("gateway").resolve("n1.log"),
                    "routing upstream=query_ready members=127.0.0.1:7000 at=2026-11-21T10:00:00Z gateway=n1\n");
            int emptyExit = Main.run(
                    new String[]{"documents", emptyRun.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + gateway.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control.getAddress().getPort()
                    ));
            assertEquals(Main.EXIT_FAILED, emptyExit);
        } finally {
            worker.stop(0);
            gateway.stop(0);
            control.stop(0);
        }
    }

    @Test
    void documentsCliDetectsFunctionalMismatchAndHttpErrors() throws Exception {
        Path runDir = tempDir.resolve("run-mismatch");
        Path gatewayDir = runDir.resolve("gateway");
        Files.createDirectories(gatewayDir);
        Files.writeString(gatewayDir.resolve("n1.log"),
                "{\"time\":1.0,\"request_id\":\"r1\",\"method\":\"GET\",\"uri\":\"/documents/pride\",\"status\":200}\n");

        HttpServer workerMismatch = startQueryWorker("n1-w1", "n1", VERSION, List.of(84, 1342), 200);
        HttpServer gatewayOk = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        HttpServer gateway503 = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 503);
        HttpServer control = startControlServer(List.of(new WorkerRef("n1-w1", "n1", workerMismatch.getAddress().getPort())), VERSION);
        try {
            Path mismatchReport = tempDir.resolve("docs-mismatch.json");
            int mismatchExit = Main.run(
                    new String[]{"documents", runDir.toString(), "--output", mismatchReport.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + gatewayOk.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control.getAddress().getPort()
                    ));
            assertEquals(Main.EXIT_FAILED, mismatchExit);
            assertEquals("FUNCTIONAL_MISMATCH",
                    TarantinoJson.mapper().readTree(mismatchReport.toFile()).get("failure_kind").asText());

            Path httpReport = tempDir.resolve("docs-503.json");
            int httpExit = Main.run(
                    new String[]{"documents", runDir.toString(), "--output", httpReport.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + gateway503.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control.getAddress().getPort()
                    ));
            assertEquals(Main.EXIT_FAILED, httpExit);
            assertEquals("HTTP_ERROR",
                    TarantinoJson.mapper().readTree(httpReport.toFile()).get("failure_kind").asText());
        } finally {
            workerMismatch.stop(0);
            gatewayOk.stop(0);
            gateway503.stop(0);
            control.stop(0);
        }
    }

    @Test
    void internalDocumentChecksValidatesDigestNotFoundInvalidAndUnavailable() throws Exception {
        String header = "Title: Pride and Prejudice\nAuthor: Jane Austen\n";
        String body = "It is a truth universally acknowledged.";
        String sha = InternalDocumentChecks.computeSha256(header, body);
        long bytes = InternalDocumentChecks.utf8ByteLength(header, body);

        HttpServer worker = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        worker.createContext("/internal/documents/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("GET".equals(method) && "/internal/documents/1342".equals(path)) {
                sendJson(exchange, 200, "application/json",
                        TarantinoJson.mapper().writeValueAsString(Map.of("book_id", 1342, "header", header, "body", body, "sha256", sha)),
                        Map.of());
            } else if ("GET".equals(method) && "/internal/documents/1342/digest".equals(path)) {
                sendJson(exchange, 200, "application/json",
                        TarantinoJson.mapper().writeValueAsString(Map.of("book_id", 1342, "node", "n1", "sha256", sha, "bytes", bytes)),
                        Map.of());
            } else if ("GET".equals(method) && path.startsWith("/internal/documents/9999")) {
                sendJson(exchange, 404, "application/problem+json",
                        "{\"type\":\"about:blank\",\"title\":\"Not Found\",\"status\":404,\"code\":\"BOOK_NOT_FOUND\",\"detail\":\"missing\"}",
                        Map.of());
            } else if ("GET".equals(method) && "/internal/documents/0".equals(path)) {
                sendJson(exchange, 400, "application/problem+json",
                        "{\"type\":\"about:blank\",\"title\":\"Bad Request\",\"status\":400,\"code\":\"INVALID_PARAMETER\",\"parameter\":\"book_id\",\"detail\":\"invalid\"}",
                        Map.of());
            } else if ("PUT".equals(method) && "/internal/documents/9999".equals(path)) {
                sendJson(exchange, 400, "application/problem+json",
                        "{\"type\":\"about:blank\",\"title\":\"Bad Request\",\"status\":400,\"code\":\"INVALID_PARAMETER\",\"parameter\":\"sha256\",\"detail\":\"digest mismatch\"}",
                        Map.of());
            } else if ("POST".equals(method) && "/internal/documents/1342/replicate".equals(path)) {
                String req = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (req.contains("\"n4\"")) {
                    sendJson(exchange, 200, "application/json",
                            TarantinoJson.mapper().writeValueAsString(Map.of("book_id", 1342, "node", "n4", "sha256", sha, "bytes", bytes)),
                            Map.of());
                } else if (req.contains("\"n9\"")) {
                    sendJson(exchange, 400, "application/problem+json",
                            "{\"type\":\"about:blank\",\"title\":\"Bad Request\",\"status\":400,\"code\":\"INVALID_PARAMETER\",\"parameter\":\"target\",\"detail\":\"no alive worker\"}",
                            Map.of());
                } else if (req.contains("\"missing-here\"")) {
                    sendJson(exchange, 404, "application/problem+json",
                            "{\"type\":\"about:blank\",\"title\":\"Not Found\",\"status\":404,\"code\":\"BOOK_NOT_FOUND\",\"detail\":\"book absent\"}",
                            Map.of());
                } else {
                    sendJson(exchange, 503, "application/problem+json",
                            "{\"type\":\"about:blank\",\"title\":\"Service Unavailable\",\"status\":503,\"code\":\"DEPENDENCY_UNAVAILABLE\",\"detail\":\"target down\"}",
                            Map.of("Retry-After", "5"));
                }
            } else {
                sendJson(exchange, 404, "application/problem+json",
                        "{\"type\":\"about:blank\",\"title\":\"Not Found\",\"status\":404}", Map.of());
            }
        });
        worker.start();
        try {
            String base = "http://127.0.0.1:" + worker.getAddress().getPort();
            int okExit = Main.run(
                    new String[]{"documents", "--internal", base, "1342", "--missing-book", "9999", "--replicate-target", "n4"},
                    Map.of());
            assertEquals(Main.EXIT_OK, okExit);

            OpenApiValidator validator = OpenApiValidator.load(RepositoryFiles.require("api/openapi.yaml"));
            InternalDocumentChecks checks = new InternalDocumentChecks(new CheckedClient(validator));
            AssertionError unavailable = assertThrows(AssertionError.class,
                    () -> checks.verifyWorkerDocuments(base, 1342, 9999, Optional.of("n5")));
            assertTrue(unavailable.getMessage().contains("503 DEPENDENCY_UNAVAILABLE"));

            AssertionError unknownTarget = assertThrows(AssertionError.class,
                    () -> checks.verifyWorkerDocuments(base, 1342, 9999, Optional.of("n9")));
            assertTrue(unknownTarget.getMessage().contains("400 INVALID_PARAMETER"));

            AssertionError missingLocally = assertThrows(AssertionError.class,
                    () -> checks.verifyWorkerDocuments(base, 1342, 9999, Optional.of("missing-here")));
            assertTrue(missingLocally.getMessage().contains("404 BOOK_NOT_FOUND"));
        } finally {
            worker.stop(0);
        }
    }

    @Test
    void equivalenceEvaluatesAllTargetsAndQueriesWhenWorkersDisagreeOnIndexVersion() throws Exception {
        String staleVersion = "g1-b27-11111111";
        HttpServer freshWorker = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        HttpServer staleWorker = startQueryWorker("n2-w1", "n2", staleVersion, List.of(1342, 84), 200);
        HttpServer gateway = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        HttpServer control = startControlServer(List.of(
                new WorkerRef("n1-w1", "n1", freshWorker.getAddress().getPort()),
                new WorkerRef("n2-w1", "n2", staleWorker.getAddress().getPort())), VERSION);

        try {
            Path oracle = tempDir.resolve("version-disagreement-oracle.json");
            Files.writeString(oracle,
                    "{\"queries\":["
                            + "{\"query\":\"pride\",\"total\":2,\"book_ids\":[1342,84]},"
                            + "{\"query\":\"whale\",\"total\":2,\"book_ids\":[1342,84]}"
                            + "]}");
            Path output = tempDir.resolve("out-version-disagreement.json");

            int exitCode = Main.run(
                    new String[]{"equivalence", oracle.toString(), "--output", output.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + gateway.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control.getAddress().getPort(),
                            "TARANTINO_REQUEST_TIMEOUT_SECONDS", "5"
                    ));

            assertEquals(Main.EXIT_FAILED, exitCode);
            JsonNode report = TarantinoJson.mapper().readTree(output.toFile());
            assertFalse(report.get("passed").asBoolean());
            assertEquals("FUNCTIONAL_MISMATCH", report.get("failure_kind").asText());
            assertEquals(VERSION, report.get("index_version").asText());
            assertEquals(3, report.get("targets").size());
            assertTrue(report.get("targets").get(0).get("passed").asBoolean());
            assertEquals(VERSION, report.get("targets").get(0).get("index_version").asText());
            assertFalse(report.get("targets").get(1).get("passed").asBoolean());
            assertEquals(staleVersion, report.get("targets").get(1).get("index_version").asText());
            assertEquals(2, report.get("targets").get(1).get("queries").size());
            assertTrue(report.get("targets").get(2).get("passed").asBoolean());
            assertEquals("gateway", report.get("targets").get(2).get("target").asText());
        } finally {
            freshWorker.stop(0);
            staleWorker.stop(0);
            gateway.stop(0);
            control.stop(0);
        }
    }

    @Test
    void equivalencePassesWithMultipleNotReadyWorkersAndExcludesThemExplicitly() throws Exception {
        HttpServer readyWorker = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        HttpServer roleInactiveWorker = startNotReadyQueryWorker("n2-w1", "n2", List.of("role_not_active"));
        HttpServer loadingWorker = startNotReadyQueryWorker("n3-w1", "n3", List.of("loading", "lagging"));
        HttpServer gateway = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        HttpServer control = startControlServer(List.of(
                new WorkerRef("n1-w1", "n1", readyWorker.getAddress().getPort()),
                new WorkerRef("n2-w1", "n2", roleInactiveWorker.getAddress().getPort()),
                new WorkerRef("n3-w1", "n3", loadingWorker.getAddress().getPort())), VERSION);

        try {
            Path oracle = tempDir.resolve("not-ready-pass-oracle.json");
            Files.writeString(oracle, "{\"queries\":[{\"query\":\"pride\",\"total\":2,\"book_ids\":[1342,84]}]}");
            Path output = tempDir.resolve("out-not-ready-pass.json");

            int exitCode = Main.run(
                    new String[]{"equivalence", oracle.toString(), "--output", output.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + gateway.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control.getAddress().getPort()
                    ));

            assertEquals(Main.EXIT_OK, exitCode);
            JsonNode report = TarantinoJson.mapper().readTree(output.toFile());
            assertTrue(report.get("passed").asBoolean());
            assertEquals(2, report.get("targets").size());
            JsonNode notReady = report.get("not_ready_workers");
            assertEquals(2, notReady.size());
            assertEquals("n2-w1", notReady.get(0).get("worker_id").asText());
            assertEquals("role_not_active", notReady.get(0).get("reasons").get(0).asText());
            assertFalse(notReady.get(0).get("participated").asBoolean());
            assertEquals("n3-w1", notReady.get(1).get("worker_id").asText());
            assertEquals(2, notReady.get(1).get("reasons").size());
            assertFalse(notReady.get(1).get("participated").asBoolean());
        } finally {
            readyWorker.stop(0);
            roleInactiveWorker.stop(0);
            loadingWorker.stop(0);
            gateway.stop(0);
            control.stop(0);
        }
    }

    @Test
    void equivalenceStillChecksHealthyTargetsWhenOneWorkerReadinessProbeFailsAndExitsWithCode3() throws Exception {
        HttpServer healthyWorker = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        HttpServer deadWorker = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int deadPort = deadWorker.getAddress().getPort();
        deadWorker.stop(0);
        HttpServer gateway = startQueryWorker("n1-w1", "n1", VERSION, List.of(1342, 84), 200);
        HttpServer control = startControlServer(List.of(
                new WorkerRef("n1-w1", "n1", healthyWorker.getAddress().getPort()),
                new WorkerRef("n2-w1", "n2", deadPort)), VERSION);

        try {
            Path oracle = tempDir.resolve("probe-error-oracle.json");
            Files.writeString(oracle, "{\"queries\":[{\"query\":\"pride\",\"total\":2,\"book_ids\":[1342,84]}]}");
            Path output = tempDir.resolve("out-probe-error.json");

            int exitCode = Main.run(
                    new String[]{"equivalence", oracle.toString(), "--output", output.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + gateway.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control.getAddress().getPort()
                    ));

            assertEquals(Main.EXIT_INFRASTRUCTURE_ERROR, exitCode);
            JsonNode report = TarantinoJson.mapper().readTree(output.toFile());
            assertFalse(report.get("passed").asBoolean());
            assertEquals("INFRASTRUCTURE_ERROR", report.get("failure_kind").asText());
            assertEquals(2, report.get("targets").size());
            assertTrue(report.get("targets").get(0).get("passed").asBoolean());
            assertTrue(report.get("targets").get(1).get("passed").asBoolean());
            assertEquals(1, report.get("not_ready_workers").size());
            assertEquals("n2-w1", report.get("not_ready_workers").get(0).get("worker_id").asText());
            assertEquals("probe_error", report.get("not_ready_workers").get(0).get("readiness_state").asText());
            assertFalse(report.get("not_ready_workers").get(0).get("participated").asBoolean());
        } finally {
            healthyWorker.stop(0);
            gateway.stop(0);
            control.stop(0);
        }
    }

    @Test
    void equivalenceDoesNotRetryPermanentOperationalErrorsAndPrioritizesFunctionalMismatchOverInfrastructureError() throws Exception {
        AtomicInteger status404Attempts = new AtomicInteger();
        HttpServer workerMismatch = startQueryWorker("n2-w1", "n2", VERSION, List.of(84, 1342), 200);
        HttpServer deadWorker = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int deadPort = deadWorker.getAddress().getPort();
        deadWorker.stop(0);
        HttpServer control404 = startControlServer(
                List.of(new WorkerRef("n2-w1", "n2", workerMismatch.getAddress().getPort())),
                exchange -> {
                    status404Attempts.incrementAndGet();
                    sendJson(exchange, 404, "application/problem+json",
                            "{\"type\":\"about:blank\",\"title\":\"Not Found\",\"status\":404}", Map.of());
                });
        HttpServer controlMixed = startControlServer(List.of(
                new WorkerRef("n1-w1", "n1", deadPort),
                new WorkerRef("n2-w1", "n2", workerMismatch.getAddress().getPort())), VERSION);

        try {
            Path oracle = tempDir.resolve("precedence-oracle.json");
            Files.writeString(oracle, "{\"queries\":[{\"query\":\"pride\",\"total\":2,\"book_ids\":[1342,84]}]}");

            int code404 = Main.run(
                    new String[]{"equivalence", oracle.toString(), "--output", tempDir.resolve("out-404.json").toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + workerMismatch.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control404.getAddress().getPort(),
                            "TARANTINO_REQUEST_TIMEOUT_SECONDS", "5"
                    ));
            assertEquals(Main.EXIT_INFRASTRUCTURE_ERROR, code404);
            assertEquals(1, status404Attempts.get());

            Path mixedOut = tempDir.resolve("out-mixed.json");
            int mixedCode = Main.run(
                    new String[]{"equivalence", oracle.toString(), "--output", mixedOut.toString()},
                    Map.of(
                            "TARANTINO_PUBLIC_URL", "http://127.0.0.1:" + workerMismatch.getAddress().getPort(),
                            "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + controlMixed.getAddress().getPort(),
                            "TARANTINO_REQUEST_TIMEOUT_SECONDS", "5"
                    ));
            assertEquals(Main.EXIT_FAILED, mixedCode);
            JsonNode mixedReport = TarantinoJson.mapper().readTree(mixedOut.toFile());
            assertEquals("FUNCTIONAL_MISMATCH", mixedReport.get("failure_kind").asText());
        } finally {
            workerMismatch.stop(0);
            control404.stop(0);
            controlMixed.stop(0);
        }
    }

    private static void assertEquivalenceFailure(
            Path oracle,
            Path output,
            String publicUrl,
            HttpServer control,
            String expectedFailureKind,
            String expectedDetailSubstring) throws Exception {
        int exitCode = Main.run(
                new String[]{"equivalence", oracle.toString(), "--output", output.toString()},
                Map.of(
                        "TARANTINO_PUBLIC_URL", publicUrl,
                        "TARANTINO_OPERATIONAL_URL", "http://127.0.0.1:" + control.getAddress().getPort(),
                        "TARANTINO_REQUEST_TIMEOUT_SECONDS", "1"
                ));
        int expectedExit = "INFRASTRUCTURE_ERROR".equals(expectedFailureKind)
                ? Main.EXIT_INFRASTRUCTURE_ERROR
                : Main.EXIT_FAILED;
        assertEquals(expectedExit, exitCode);
        assertTrue(Files.isRegularFile(output));
        JsonNode report = TarantinoJson.mapper().readTree(output.toFile());
        assertFalse(report.get("passed").asBoolean());
        assertEquals(expectedFailureKind, report.get("failure_kind").asText());
        assertTrue(report.get("failure_detail").asText().contains(expectedDetailSubstring),
                "Expected failure_detail to contain '" + expectedDetailSubstring + "' but was: "
                        + report.get("failure_detail").asText());
    }

    private record WorkerRef(String workerId, String node, int port) {
    }

    private static HttpServer startControlServer(List<WorkerRef> workers, String version) throws IOException {
        return startControlServer(workers, exchange ->
                sendJson(exchange, 200, "application/json", "{\"index_version\":\"" + version + "\"}", Map.of()));
    }

    private static HttpServer startControlServer(List<WorkerRef> workers, HttpHandler indexStatusHandler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String workerItems = workers.stream()
                .map(w -> "{\"worker_id\":\"" + w.workerId() + "\",\"node\":\"" + w.node() + "\",\"host\":\"127.0.0.1\",\"port\":" + w.port() + ",\"alive\":true,\"roles_active\":[\"query\"]}")
                .collect(Collectors.joining(","));
        server.createContext("/control/workers", exchange ->
                sendJson(exchange, 200, "application/json", "{\"workers\":[" + workerItems + "]}", Map.of()));
        server.createContext("/index/status", indexStatusHandler);
        server.start();
        return server;
    }

    private static HttpServer startNotReadyQueryWorker(String workerId, String node, List<String> reasons) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String reasonsJson = reasons.stream().map(reason -> "\"" + reason + "\"").collect(Collectors.joining(","));
        server.createContext("/ready/query", exchange -> sendJson(exchange, 503, "application/json",
                "{\"ready\":false,\"worker_id\":\"" + workerId + "\",\"node\":\"" + node
                        + "\",\"design\":\"local\",\"generation\":null,\"index_version\":null,\"books\":0,\"lag_seconds\":0,\"reasons\":["
                        + reasonsJson + "]}",
                Map.of("Retry-After", "5")));
        server.start();
        return server;
    }

    private static HttpServer startQueryWorker(String workerId, String node, String version, List<Integer> allIds, int searchStatus)
            throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ready/query", exchange -> sendJson(exchange, 200, "application/json",
                "{\"ready\":true,\"worker_id\":\"" + workerId + "\",\"node\":\"" + node + "\",\"design\":\"local\",\"generation\":1,\"index_version\":\"" + version + "\",\"books\":" + allIds.size() + ",\"lag_seconds\":0,\"reasons\":[]}",
                Map.of()));
        server.createContext("/search", exchange -> handleSearch(exchange, workerId, node, version, allIds, searchStatus, false));
        server.createContext("/documents/", exchange -> handleSearch(exchange, workerId, node, version, allIds, searchStatus, true));
        server.start();
        return server;
    }

    private static void handleSearch(
            HttpExchange exchange, String workerId, String node, String version, List<Integer> allIds, int status, boolean fromDocuments)
            throws IOException {
        if (status != 200) {
            sendJson(exchange, status, "application/problem+json",
                    "{\"type\":\"about:blank\",\"title\":\"Service Unavailable\",\"status\":" + status + ",\"code\":\"NOT_READY\"}",
                    Map.of("X-Request-Id", "req-err", "Retry-After", "5"));
            return;
        }
        int offset = parseParam(exchange.getRequestURI().getRawQuery(), "offset", 0);
        int limit = parseParam(exchange.getRequestURI().getRawQuery(), "limit", 20);
        String queryEcho = fromDocuments
                ? exchange.getRequestURI().getPath().substring("/documents/".length())
                : URLDecoder.decode(parseStringParam(exchange.getRequestURI().getRawQuery(), "q", "pride"), StandardCharsets.UTF_8);
        int from = Math.min(offset, allIds.size());
        int to = Math.min(from + limit, allIds.size());
        List<Integer> page = allIds.subList(from, to);
        String resultsJson = page.stream()
                .map(id -> "{\"book_id\":" + id + ",\"title\":\"Book " + id + "\",\"author\":\"Author\",\"language\":\"en\",\"year\":1998}")
                .collect(Collectors.joining(","));
        String body = "{\"query\":\"" + queryEcho + "\",\"filters\":{},\"total\":" + allIds.size()
                + ",\"offset\":" + offset + ",\"limit\":" + limit + ",\"results\":[" + resultsJson + "]}";
        sendJson(exchange, 200, "application/json", body, Map.of(
                "X-Request-Id", "req-ok",
                "X-Tarantino-Worker", workerId,
                "X-Tarantino-Node", node,
                "X-Tarantino-Index-Version", version
        ));
    }

    private static int parseParam(String rawQuery, String name, int defaultValue) {
        String value = parseStringParam(rawQuery, name, null);
        return value == null ? defaultValue : Integer.parseInt(value);
    }

    private static String parseStringParam(String rawQuery, String name, String defaultValue) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return defaultValue;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) {
                return pair.substring(eq + 1);
            }
        }
        return defaultValue;
    }

    private static void sendJson(HttpExchange exchange, int status, String contentType, String body, Map<String, String> headers)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", contentType);
        headers.forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
