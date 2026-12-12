package org.ulpgc.tarantino.bench.faultload;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntSupplier;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaultLoadToolTest {

    @TempDir
    Path tempDir;

    private HttpServer gateway;

    @AfterEach
    void stopGateway() {
        if (gateway != null) {
            gateway.stop(0);
        }
    }

    @Test
    void rejectsWrongUsageArguments() {
        CountDownLatch stop = new CountDownLatch(0);
        FaultLoadTool.HookRegistrar noop = action -> () -> {
        };
        assertEquals(FaultLoadTool.WRONG_USAGE, FaultLoadTool.run(List.of(), Map.of(), Clock.systemUTC(), null, noop, stop));
        assertEquals(FaultLoadTool.WRONG_USAGE, FaultLoadTool.run(List.of("only-run-dir"), Map.of(), Clock.systemUTC(), null, noop, stop));
        assertEquals(FaultLoadTool.WRONG_USAGE, FaultLoadTool.run(List.of("run", "http://127.0.0.1:80", "extra"), Map.of(), Clock.systemUTC(), null, noop, stop));
        assertEquals(FaultLoadTool.WRONG_USAGE, FaultLoadTool.run(List.of(" ", "http://127.0.0.1:80"), Map.of(), Clock.systemUTC(), null, noop, stop));
    }

    @Test
    void sigtermShutdownHookCancelsInFlightDrainsGapFreeSequenceCompressesGzipAndDeletesLiveCsv() throws Exception {
        Path workloadDir = prepareWorkload(tempDir.resolve("workload"));
        Path runDir = tempDir.resolve("run-sigterm");

        AtomicInteger requestCount = new AtomicInteger();
        CountDownLatch inFlightObserved = new CountDownLatch(1);
        CountDownLatch holdInFlight = new CountDownLatch(1);

        gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        gateway.createContext("/documents/", exchange -> {
            int n = requestCount.incrementAndGet();
            boolean isProbe = exchange.getRequestURI().getPath().contains("watson");
            if (!isProbe && n >= 10 && inFlightObserved.getCount() > 0) {
                inFlightObserved.countDown();
                try {
                    holdInFlight.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            String body = isProbe
                    ? "{\"total\":1,\"results\":[{\"book_id\":42}]}"
                    : "{\"total\":1,\"results\":[{\"book_id\":7}]}";
            exchange.getResponseHeaders().set("X-Request-Id", "req-" + n);
            exchange.getResponseHeaders().set("X-Tarantino-Worker", "n1-w1");
            exchange.getResponseHeaders().set("X-Tarantino-Node", "n1");
            exchange.getResponseHeaders().set("X-Tarantino-Index-Version", "v1");
            respond(exchange, 200, body);
        });
        gateway.start();

        String publicUrl = "http://127.0.0.1:" + gateway.getAddress().getPort();
        Map<String, String> env = Map.of(
                FaultLoadTool.ENV_WORKLOAD, workloadDir.toString(),
                FaultLoadRuntimeConfig.ENV_FAULT_RATE, "40");

        AtomicReference<IntSupplier> registeredHook = new AtomicReference<>();
        CountDownLatch hookRegistered = new CountDownLatch(1);
        CountDownLatch stopSignal = new CountDownLatch(1);
        FaultLoadTool.HookRegistrar registrar = action -> {
            registeredHook.set(action);
            hookRegistered.countDown();
            return () -> {
            };
        };

        ExecutorService runner = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> exitCode = runner.submit(() -> FaultLoadTool.run(
                    List.of(runDir.toString(), publicUrl),
                    env,
                    Clock.systemUTC(),
                    null,
                    registrar,
                    stopSignal));

            assertTrue(hookRegistered.await(3, TimeUnit.SECONDS));
            assertTrue(inFlightObserved.await(5, TimeUnit.SECONDS));

            Path liveCsv = runDir.resolve("load").resolve("fault-load.csv");
            Path compressedCsv = runDir.resolve("load").resolve("fault-load.csv.gz");
            long waitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            boolean liveHasProbeOk = false;
            while (System.nanoTime() < waitDeadline) {
                if (Files.exists(liveCsv)) {
                    List<String> currentLines = Files.readAllLines(liveCsv, StandardCharsets.UTF_8);
                    if (currentLines.stream().anyMatch(line -> line.contains(",probe,200,") && line.endsWith(",ok"))) {
                        liveHasProbeOk = true;
                        break;
                    }
                }
                Thread.sleep(15L);
            }
            assertTrue(liveHasProbeOk, "Expected at least one flushed probe ok row in live fault-load.csv before SIGTERM");
            assertFalse(Files.exists(compressedCsv));

            IntSupplier sigtermHook = registeredHook.get();
            assertNotNull(sigtermHook);
            Future<Integer> hookStatus = runner.submit(sigtermHook::getAsInt);

            assertEquals(FaultLoadTool.DONE, exitCode.get(10, TimeUnit.SECONDS));
            assertEquals(FaultLoadTool.DONE, hookStatus.get(10, TimeUnit.SECONDS));

            assertFalse(Files.exists(liveCsv));
            assertTrue(Files.exists(compressedCsv));

            List<String> lines = readGzipLines(compressedCsv);
            assertEquals(FaultLoadCsvWriter.HEADER, lines.getFirst());
            assertTrue(lines.size() >= 10, "Expected at least 9 sample rows, got " + (lines.size() - 1));

            List<Long> sequences = new ArrayList<>();
            boolean sawProbeOk = false;
            for (int i = 1; i < lines.size(); i++) {
                String[] fields = lines.get(i).split(",", -1);
                assertEquals(14, fields.length);
                sequences.add(Long.parseLong(fields[0]));
                if ("probe".equals(fields[5]) && "ok".equals(fields[13])) {
                    sawProbeOk = true;
                }
            }
            Set<Long> unique = new TreeSet<>(sequences);
            assertEquals(sequences.size(), unique.size(), "Duplicate sequence numbers detected");
            long expected = 1L;
            for (Long seq : unique) {
                assertEquals(expected, seq.longValue(), "Gap in sequence numbers detected");
                expected++;
            }
            assertTrue(sawProbeOk, "Expected at least one validated probe row");
        } finally {
            holdInFlight.countDown();
            runner.shutdownNow();
        }
    }

    @Test
    void leavesLiveCsvIntactAndSkipsGzipWhenProbesFileIsMissing() throws IOException {
        Path emptyWorkload = tempDir.resolve("missing-probes-workload");
        Files.createDirectories(emptyWorkload);
        Files.writeString(emptyWorkload.resolve("queries.txt"), "sherlock\n", StandardCharsets.UTF_8);
        Path runDir = tempDir.resolve("run-missing-probes");

        int code = FaultLoadTool.run(
                List.of(runDir.toString(), "http://127.0.0.1:8080"),
                Map.of(FaultLoadTool.ENV_WORKLOAD, emptyWorkload.toString()),
                Clock.systemUTC(),
                null,
                action -> () -> {
                },
                new CountDownLatch(0));

        assertEquals(FaultLoadTool.FAILED, code);
        assertTrue(Files.exists(runDir.resolve("load").resolve("fault-load.csv")));
        assertFalse(Files.exists(runDir.resolve("load").resolve("fault-load.csv.gz")));
    }

    private static Path prepareWorkload(Path workloadDir) throws IOException {
        Files.createDirectories(workloadDir.resolve("expected"));
        Files.writeString(workloadDir.resolve("queries.txt"), "sherlock\nholmes\nlove\npride\n", StandardCharsets.UTF_8);
        Files.writeString(
                workloadDir.resolve("expected").resolve("probes.json"),
                "{\"queries\":[{\"query\":\"watson\",\"total\":1,\"book_ids\":[42]}]}\n",
                StandardCharsets.UTF_8);
        return workloadDir;
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static List<String> readGzipLines(Path gzipPath) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(gzipPath)), StandardCharsets.UTF_8))) {
            return reader.lines().toList();
        }
    }
}
