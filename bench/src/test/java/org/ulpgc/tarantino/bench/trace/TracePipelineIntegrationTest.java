package org.ulpgc.tarantino.bench.trace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TracePipelineIntegrationTest {

    private static final String LOAD_HEADER =
            "instant,path,status,latency_us,request_id,worker,node,index_version,computed_by,error_kind";

    private final LoadCsvReader loadReader = new LoadCsvReader();
    private final GatewayLogParser gatewayParser = new GatewayLogParser();
    private final WorkerEventParser workerParser = new WorkerEventParser();
    private final RequestCorrelator correlator = new RequestCorrelator();
    private final TraceAnalyzer analyzer = new TraceAnalyzer();

    @Test
    void executesFullEndToEndPipelineFromRunDirectoryLayoutThroughTraceAnalyzer(@TempDir Path runDir) throws IOException {
        writeManifest(runDir.resolve("manifest.json"));

        writeFile(runDir.resolve("logs/n4/worker.log"),
                "worker-1  | 2026-12-08T10:00:02.000Z INFO role name=query from=STARTING to=ACTIVE assignment=1 at=2026-12-08T10:00:02.000Z worker=n4-w1 node=n4\n"
                        + "worker-1  | 2026-12-08T10:00:05.000Z INFO migration event=completed planned=12 completed=12 took_ms=2000 at=2026-12-08T10:00:05.000Z worker=n4-w1 node=n4\n"
                        + "worker-1  | 2026-12-08T10:00:06.000Z INFO ordinary log line ignored\n");

        writeGzip(runDir.resolve("logs/n3/worker.log.gz"),
                "2026-12-08T10:00:22.000Z role name=query from=STARTING to=ACTIVE assignment=1 at=2026-12-08T10:00:22.000Z worker=n3-w1 node=n3\n");

        writeFile(runDir.resolve("logs/n2/worker.log"),
                "worker-1  | 2026-12-08T10:00:31.000Z role name=query from=ACTIVE to=STOPPED assignment=2 at=2026-12-08T10:00:31.000Z worker=n2-w1 node=n2\n"
                        + "worker-1  | 2026-12-08T10:00:36.000Z role name=query from=STARTING to=ACTIVE assignment=3 at=2026-12-08T10:00:36.000Z worker=n2-w1 node=n2\n");

        Instant t0 = Instant.parse("2026-12-08T10:00:00.000Z");
        String gatewayLog = String.join("\n",
                "gateway-1  | 2026-12-08T10:00:04.500Z routing upstream=query_ready members=10.0.0.11:7000,10.0.0.12:7000,10.0.0.13:7000,10.0.0.14:7000 at=2026-12-08T10:00:04.500Z gateway=n1",
                gatewayJson(t0.plusMillis(4_500L), "req-join", "/documents/love", 200, "10.0.0.14:7000", "200", 0.015, "0.014"),
                gatewayJson(t0.plusMillis(11_500L), "req-leave-retry", "/documents/whale", 200, "10.0.0.13:7000, 10.0.0.11:7000", "502, 200", 0.025, "0.002, 0.020"),
                gatewayJson(t0.plusMillis(12_500L), "req-leave-fail", "/documents/whale", 503, "10.0.0.13:7000", "503", 0.010, "0.009"),
                "2026-12-08T10:00:13.500Z routing upstream=query_ready members=10.0.0.11:7000,10.0.0.12:7000,10.0.0.14:7000 at=2026-12-08T10:00:13.500Z gateway=n1",
                "2026-12-08T10:00:24.500Z routing upstream=query_ready members=10.0.0.11:7000,10.0.0.12:7000,10.0.0.13:7000,10.0.0.14:7000 at=2026-12-08T10:00:24.500Z gateway=n1",
                gatewayJson(t0.plusMillis(25_500L), "req-recover", "/documents/pride", 200, "10.0.0.13:7000", "200", 0.012, "0.011"),
                "2026-12-08T10:00:33.500Z routing upstream=query_ready members=10.0.0.11:7000,10.0.0.13:7000,10.0.0.14:7000 at=2026-12-08T10:00:33.500Z gateway=n1",
                "2026-12-08T10:00:38.500Z routing upstream=query_ready members=10.0.0.11:7000,10.0.0.12:7000,10.0.0.13:7000,10.0.0.14:7000 at=2026-12-08T10:00:38.500Z gateway=n1",
                gatewayJson(t0.plusMillis(39_500L), "req-role-back", "/documents/star", 200, "10.0.0.12:7000", "200", 0.010, "0.009"),
                "2026-12-08T10:00:52.500Z routing upstream=query_ready members=10.0.0.11:7000,10.0.0.12:7000,10.0.0.13:7000 at=2026-12-08T10:00:52.500Z gateway=n1") + "\n";
        writeGzip(runDir.resolve("gateway/n1.log.gz"), gatewayLog);

        String loadCsv = String.join("\n",
                LOAD_HEADER,
                "2026-12-08T09:59:45.000Z,/documents/base,200,10000,req-base-1,n1-w1,n1,1,grid,none",
                "2026-12-08T09:59:55.000Z,/documents/base,200,20000,req-base-2,n1-w1,n1,1,grid,none",
                "2026-12-08T10:00:03.500Z,/documents/mig,200,45000,req-mig-1,n1-w1,n1,1,grid,none",
                "2026-12-08T10:00:04.000Z,/documents/love,200,15000,req-join,n4-w1,n4,1,grid,none",
                "2026-12-08T10:00:11.000Z,/documents/whale,200,25000,req-leave-retry,n1-w1,n1,1,grid,none",
                "2026-12-08T10:00:12.000Z,/documents/whale,503,10000,req-leave-fail,n3-w1,n3,1,grid,http_error",
                "2026-12-08T10:00:12.500Z,/documents/whale,,2000000,,,,1,grid,timeout",
                "2026-12-08T10:00:25.000Z,/documents/pride,200,12000,req-recover,n3-w1,n3,1,grid,none",
                "2026-12-08T10:00:39.000Z,/documents/star,200,10000,req-role-back,n2-w1,n2,1,grid,none") + "\n";
        writeGzip(runDir.resolve("load/fault-load.csv.gz"), loadCsv);

        writeFile(runDir.resolve("trace-cases.json"), """
                {
                  "cases": [
                    {
                      "kind": "join",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n4-w1",
                      "command_at": "2026-12-08T10:00:00.000Z",
                      "health_ok_at": "2026-12-08T10:00:01.000Z",
                      "ready_ok_at": "2026-12-08T10:00:02.500Z"
                    },
                    {
                      "kind": "leave",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n3-w1",
                      "command_at": "2026-12-08T10:00:10.000Z"
                    },
                    {
                      "kind": "recover",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n3-w1",
                      "command_at": "2026-12-08T10:00:20.000Z",
                      "health_ok_at": "2026-12-08T10:00:21.000Z",
                      "ready_ok_at": "2026-12-08T10:00:22.500Z"
                    },
                    {
                      "kind": "role_move",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n2-w1",
                      "command_at": "2026-12-08T10:00:30.000Z",
                      "rejoin_command_at": "2026-12-08T10:00:35.000Z",
                      "ready_ok_at": "2026-12-08T10:00:36.500Z"
                    },
                    {
                      "kind": "leave",
                      "repetition": 1,
                      "counted": false,
                      "instance": "n4-w1",
                      "command_at": "2026-12-08T10:00:50.000Z"
                    }
                  ]
                }
                """);

        TraceRunLayout layout = TraceRunLayout.forRun(runDir);
        Map<String, String> workerEndpoints = ManifestWorkerEndpoints.read(layout.manifestFile());
        ClockAdjustment clockAdjustment = buildStartClockAdjustment(layout.manifestFile());
        List<TraceCaseInput> cases = TraceCasesReader.read(layout.traceCasesFile());
        List<LoadObservation> loadObservations = loadReader.readFile(layout.faultLoadCsv().orElseThrow());

        List<GatewayAccessEntry> accessEntries = new ArrayList<>();
        List<GatewayRoutingEntry> routingEntries = new ArrayList<>();
        for (TraceRunLayout.GatewayLogFile gw : layout.gatewayLogs()) {
            GatewayLogParser.ParseResult parsed = gatewayParser.parseFile(gw.path());
            assertEquals(0, parsed.malformedRecords().size());
            accessEntries.addAll(parsed.accessEntries());
            routingEntries.addAll(parsed.routingEntries());
        }

        List<RoleEvent> roleEvents = new ArrayList<>();
        List<MigrationEvent> migrationEvents = new ArrayList<>();
        for (TraceRunLayout.WorkerLogFile workerLog : layout.workerLogs()) {
            WorkerEventParser.ParseResult parsed = workerParser.parseFile(workerLog.path());
            assertEquals(0, parsed.malformedRecords().size());
            roleEvents.addAll(parsed.roleEvents());
            migrationEvents.addAll(parsed.migrationEvents());
        }

        List<HealthObservation> health = List.of(
                HealthObservation.of(t0.plusSeconds(3), "n4-w1", "10.0.0.14", 7000, HealthObservation.State.PASSING),
                HealthObservation.of(t0.plusSeconds(12), "n3-w1", "10.0.0.13", 7000, HealthObservation.State.CRITICAL),
                HealthObservation.of(t0.plusSeconds(23), "n3-w1", "10.0.0.13", 7000, HealthObservation.State.PASSING),
                HealthObservation.of(t0.plusSeconds(32), "n2-w1", "10.0.0.12", 7000, HealthObservation.State.CRITICAL),
                HealthObservation.of(t0.plusSeconds(37), "n2-w1", "10.0.0.12", 7000, HealthObservation.State.PASSING));

        RoutingTimeline timeline = RoutingTimeline.of(routingEntries, clockAdjustment);
        RequestCorrelator.CorrelationResult correlation = correlator.correlate(loadObservations, accessEntries);
        TraceAnalyzer.TraceAnalysisResult result = analyzer.analyze(new TraceAnalyzer.AnalysisInput(
                cases,
                timeline,
                correlation,
                health,
                roleEvents,
                migrationEvents,
                workerEndpoints,
                clockAdjustment,
                Optional.of("n1")));

        assertEquals(5, result.caseAnalyses().size());
        assertEquals(0, result.diagnostics().size());

        TraceAnalyzer.CaseAnalysis join = result.caseAnalyses().get(0);
        assertEquals(Optional.of("10.0.0.14:7000"), join.resolvedEndpoint());
        assertEquals(4.0, join.joinPropagationSeconds().value().orElseThrow(), 1e-6);
        assertEquals(2.5, join.joinReadySeconds().value().orElseThrow(), 1e-6);
        assertEquals(1, join.migrations().size());
        assertEquals(2.0, join.migrations().getFirst().durationSeconds(), 1e-6);
        assertEquals(45.0, join.migrations().getFirst().migrationLatencyP95Millis().value().orElseThrow(), 1e-6);
        assertEquals(20.0, join.migrations().getFirst().baselineLatencyP95Millis().value().orElseThrow(), 1e-6);

        TraceAnalyzer.CaseAnalysis leave = result.caseAnalyses().get(1);
        assertEquals(3.0, leave.leavePropagationSeconds().value().orElseThrow(), 1e-6);
        assertEquals(2L, leave.requestsFailedWhileLeaving().value().orElseThrow());
        assertEquals(1L, leave.requestsRetried().value().orElseThrow());
        assertEquals(2L, leave.requestsFailed().value().orElseThrow());

        TraceAnalyzer.CaseAnalysis recover = result.caseAnalyses().get(2);
        assertEquals(4.0, recover.recoverPropagationSeconds().value().orElseThrow(), 1e-6);

        TraceAnalyzer.CaseAnalysis roleMove = result.caseAnalyses().get(3);
        assertEquals(3.0, roleMove.leavePropagationSeconds().value().orElseThrow(), 1e-6);
        assertEquals(3.0, roleMove.roleRejoinPropagationSeconds().value().orElseThrow(), 1e-6);

        TraceAnalyzer.CaseAnalysis uncountedCleanup = result.caseAnalyses().get(4);
        assertFalse(uncountedCleanup.input().counted());
        assertEquals(2.0, uncountedCleanup.leavePropagationSeconds().value().orElseThrow(), 1e-6);
        assertEquals(1, result.aggregatedMetrics().leavePropagationSeconds().value().orElseThrow().count());
    }

    @Test
    void executesPipelineOverTrialScopedLayoutWithoutCrossTrialLeakage(@TempDir Path runDir) throws IOException {
        writeManifest(runDir.resolve("manifest.json"));
        writeFile(runDir.resolve("logs/W3-local-r1/n4/worker.log"),
                "2026-12-08T10:00:01.000Z role name=query from=STARTING to=ACTIVE assignment=1 at=2026-12-08T10:00:01.000Z worker=n4-w1 node=n4\n");
        writeFile(runDir.resolve("logs/W3-local-r2/n4/worker.log"),
                "2026-12-08T10:00:00.100Z role name=query from=STARTING to=ACTIVE assignment=1 at=2026-12-08T10:00:00.100Z worker=n4-w1 node=n4\n");
        writeGzip(runDir.resolve("gateway/W3-local-r1/n1.log.gz"),
                "routing upstream=query_ready members=10.0.0.14:7000 at=2026-12-08T10:00:02.500Z gateway=n1\n");
        writeGzip(runDir.resolve("gateway/W3-local-r2/n1.log.gz"),
                "routing upstream=query_ready members=10.0.0.14:7000 at=2026-12-08T10:00:00.500Z gateway=n1\n");
        writeGzip(runDir.resolve("load/W3-local-r1-measure.csv.gz"),
                LOAD_HEADER + "\n2026-12-08T10:00:03.000Z,/documents/love,200,8000,req-t1,n4-w1,n4,1,local,none\n");

        TraceRunLayout layout = TraceRunLayout.forTrial(runDir, "W3-local-r1");
        Map<String, String> endpoints = ManifestWorkerEndpoints.read(layout.manifestFile());
        ClockAdjustment adjustment = buildStartClockAdjustment(layout.manifestFile());
        List<LoadObservation> loads = loadReader.readFile(layout.trialLoadCsv("measure").orElseThrow());
        List<GatewayRoutingEntry> routings = gatewayParser.parseFile(layout.gatewayLogs().getFirst().path()).routingEntries();
        List<RoleEvent> roles = workerParser.parseFile(layout.workerLogs().getFirst().path()).roleEvents();

        Instant t0 = Instant.parse("2026-12-08T10:00:00.000Z");
        TraceAnalyzer.TraceAnalysisResult result = analyzer.analyze(new TraceAnalyzer.AnalysisInput(
                List.of(TraceCaseInput.singleCommand(
                        TraceCaseInput.CaseKind.JOIN, 1, true, "n4-w1", Optional.empty(),
                        t0, Optional.empty(), Optional.of(t0.plusSeconds(1)), Optional.empty())),
                RoutingTimeline.of(routings, adjustment),
                correlator.correlate(loads, List.of()),
                List.of(),
                roles,
                List.of(),
                endpoints,
                adjustment,
                Optional.of("n1")));

        assertEquals(2.0, result.caseAnalyses().getFirst().joinPropagationSeconds().value().orElseThrow(), 1e-6);
    }

    @Test
    void handlesEmptyLogsMalformedLinesCorruptGzipAndAmbiguousDuplicatesCleanly(@TempDir Path runDir) throws IOException {
        writeManifest(runDir.resolve("manifest.json"));
        writeFile(runDir.resolve("logs/n4/worker.log"), "");
        writeFile(runDir.resolve("gateway/n1.log"),
                "{\"time\":\"bad-time\",\"request_id\":\"bad\"}\n"
                        + "routing upstream=query_ready members=10.0.0.14:7000 at=2026-12-08T10:00:02.500Z gateway=n1\n");
        writeFile(runDir.resolve("load/fault-load.csv"),
                LOAD_HEADER + "\n"
                        + "2026-12-08T10:00:01.000Z,/documents/a,200,1000,dup-1,n1-w1,n1,1,local,none\n"
                        + "2026-12-08T10:00:01.100Z,/documents/a,503,2000,dup-1,n1-w1,n1,1,local,http_error\n");

        TraceRunLayout layout = TraceRunLayout.forRun(runDir);
        WorkerEventParser.ParseResult emptyWorker = workerParser.parseFile(layout.workerLogs().getFirst().path());
        assertEquals(0, emptyWorker.roleEvents().size());
        assertEquals(0, emptyWorker.malformedRecords().size());

        GatewayLogParser.ParseResult mixedGateway = gatewayParser.parseFile(layout.gatewayLogs().getFirst().path());
        assertEquals(1, mixedGateway.malformedRecords().size());
        assertEquals(1, mixedGateway.routingEntries().size());

        List<LoadObservation> loads = loadReader.readFile(layout.faultLoadCsv().orElseThrow());
        RequestCorrelator.CorrelationResult correlation = correlator.correlate(loads, mixedGateway.accessEntries());
        assertTrue(correlation.hasAmbiguousDuplicates());

        Instant t0 = Instant.parse("2026-12-08T10:00:00.000Z");
        ClockAdjustment adjustment = buildStartClockAdjustment(layout.manifestFile());
        TraceAnalyzer.TraceAnalysisResult result = analyzer.analyze(new TraceAnalyzer.AnalysisInput(
                List.of(TraceCaseInput.singleCommand(
                        TraceCaseInput.CaseKind.JOIN, 1, true, "n4-w1", Optional.empty(),
                        t0, Optional.empty(), Optional.empty(), Optional.empty())),
                RoutingTimeline.of(mixedGateway.routingEntries(), adjustment),
                correlation,
                List.of(),
                emptyWorker.roleEvents(),
                emptyWorker.migrationEvents(),
                ManifestWorkerEndpoints.read(layout.manifestFile()),
                adjustment,
                Optional.of("n1")));

        TraceAnalyzer.CaseAnalysis analysis = result.caseAnalyses().getFirst();
        assertEquals(MetricValue.UnavailableReason.MISSING_EVENT, analysis.joinReadySeconds().unavailableReason().orElseThrow());
        assertEquals(MetricValue.UnavailableReason.AMBIGUOUS_CORRELATION, analysis.requestsFailed().unavailableReason().orElseThrow());
        assertEquals(MetricValue.UnavailableReason.AMBIGUOUS_CORRELATION, analysis.requestsRetried().unavailableReason().orElseThrow());

        Path corruptGateway = runDir.resolve("gateway/n2.LOG.GZ");
        Files.write(corruptGateway, new byte[]{0x01, 0x02, 0x03, 0x04});
        assertThrows(IOException.class, () -> gatewayParser.parseFile(corruptGateway));
        Files.delete(corruptGateway);

        Path corruptWorker = runDir.resolve("logs/n2/worker.LOG.GZ");
        Files.createDirectories(corruptWorker.getParent());
        Files.write(corruptWorker, new byte[]{0x01, 0x02, 0x03, 0x04});
        assertThrows(IOException.class, () -> workerParser.parseFile(corruptWorker));
        Files.delete(corruptWorker);
    }

    private static ClockAdjustment buildStartClockAdjustment(Path manifestFile) throws IOException {
        Map<String, ClockAdjustment.NodeManifestOffsets> rawOffsets = ClockAdjustment.readManifestOffsets(manifestFile);
        Map<String, Duration> chosen = new LinkedHashMap<>();
        for (Map.Entry<String, ClockAdjustment.NodeManifestOffsets> entry : rawOffsets.entrySet()) {
            entry.getValue().atStart().ifPresent(offset -> chosen.put(entry.getKey(), offset));
        }
        return ClockAdjustment.of(chosen);
    }

    private static void writeManifest(Path manifestFile) throws IOException {
        String manifest = """
                {
                  "run_id": "20261208-100000-routing-trace-grid-3019851",
                  "nodes": [
                    {
                      "name": "n1",
                      "address": "10.0.0.11",
                      "clock_offset_at_start": { "offset_ms": 500.0 },
                      "processes": {
                        "worker": { "tarantino_variables": { "TARANTINO_WORKER_ID": "n1-w1", "TARANTINO_PORT": "7000" } }
                      }
                    },
                    {
                      "name": "n2",
                      "address": "10.0.0.12",
                      "clock_offset_at_start": { "offset_ms": 0.0 },
                      "processes": {
                        "worker": { "tarantino_variables": { "TARANTINO_WORKER_ID": "n2-w1", "TARANTINO_PORT": "7000" } }
                      }
                    },
                    {
                      "name": "n3",
                      "address": "10.0.0.13",
                      "clock_offset_at_start": { "offset_ms": 0.0 },
                      "processes": {
                        "worker": { "tarantino_variables": { "TARANTINO_WORKER_ID": "n3-w1", "TARANTINO_PORT": "7000" } }
                      }
                    },
                    {
                      "name": "n4",
                      "address": "10.0.0.14",
                      "clock_offset_at_start": { "offset_ms": 0.0 },
                      "processes": {
                        "worker": { "tarantino_variables": { "TARANTINO_WORKER_ID": "n4-w1", "TARANTINO_PORT": "7000" } }
                      }
                    }
                  ]
                }
                """;
        writeFile(manifestFile, manifest);
    }

    private static String gatewayJson(
            Instant time,
            String requestId,
            String uri,
            int status,
            String upstreamAddr,
            String upstreamStatus,
            double requestTime,
            String upstreamResponseTime) {
        long seconds = time.getEpochSecond();
        long millis = time.getNano() / 1_000_000L;
        String msec = String.format("%d.%03d", seconds, millis);
        return "{\"time\":" + msec
                + ",\"request_id\":\"" + requestId
                + "\",\"method\":\"GET\",\"uri\":\"" + uri
                + "\",\"status\":" + status
                + ",\"upstream_addr\":\"" + upstreamAddr
                + "\",\"upstream_status\":\"" + upstreamStatus
                + "\",\"request_time\":" + requestTime
                + ",\"upstream_response_time\":\"" + upstreamResponseTime + "\"}";
    }

    private static void writeFile(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }

    private static void writeGzip(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        try (Writer writer = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(path)), StandardCharsets.UTF_8)) {
            writer.write(content);
        }
    }
}
