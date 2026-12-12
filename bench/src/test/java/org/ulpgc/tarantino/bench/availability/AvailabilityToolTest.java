package org.ulpgc.tarantino.bench.availability;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.fault.FaultRun;
import org.ulpgc.tarantino.bench.manifest.ClockOffset;
import org.ulpgc.tarantino.bench.manifest.Manifest;
import org.ulpgc.tarantino.bench.manifest.NodeManifest;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AvailabilityToolTest {

    private static final Instant FAILED_AT = Instant.parse("2026-12-09T10:00:10Z");
    private static final Instant RESTORED_AT = Instant.parse("2026-12-09T10:00:20Z");
    private static final Instant RECOVERED_AT = Instant.parse("2026-12-09T10:00:25Z");
    private static final String HEADER = "sequence,scheduled_at,started_at,completed_at,path,kind,status,latency_us,request_id,worker,node,index_version,error_kind,probe";
    private static final String BEFORE = "\"scenario=F1-one-node,design=local,period=before\"";
    private static final String DURING = "\"scenario=F1-one-node,design=local,period=during\"";
    private static final String AFTER = "\"scenario=F1-one-node,design=local,period=after\"";

    private static final LocalTime LOAD_START = LocalTime.parse("10:00:00");
    private static final Duration TICK = Duration.ofMillis(500);

    @TempDir
    Path run;

    @Test
    void reportsEachPeriodAndEverySecondOfTheLoad() throws IOException {
        writeFault(RECOVERED_AT);
        writeLoad(List.of(
                row("10:00:14.000", "10:00:14.002", "query", "200", "9000", "", ""),
                row("10:00:08.000", "10:00:08.005", "query", "200", "10000", "", ""),
                row("10:00:10.500", "10:00:10.501", "query", "", "", "timeout", ""),
                row("10:00:09.000", "10:00:09.001", "probe", "200", "30000", "", "ok"),
                row("10:00:11.000", "10:00:11.001", "query", "503", "4000", "http_error", ""),
                row("10:00:11.500", "", "query", "", "", "saturated", ""),
                row("10:00:12.000", "10:00:12.001", "probe", "", "", "connection_error", ""),
                row("10:00:20.000", "10:00:20.001", "probe", "200", "12000", "", "incorrect_total"),
                row("10:00:21.000", "", "query", "", "", "cancelled", ""),
                restoredWorkerAnswer("10:00:23.500")));

        assertEquals(0, AvailabilityTool.run(List.of(run.toString())));

        String summary = Files.readString(run.resolve("summary.csv"));
        List.of("requests_ok," + BEFORE + ",2.00", "latency_p50," + BEFORE + ",10.00", "latency_max," + BEFORE + ",30.00",
                "requests_ok," + DURING + ",1.00", "requests_failed," + DURING + ",2.00", "requests_timeout," + DURING + ",1.00",
                "requests_saturated," + DURING + ",1.00", "unavailable_seconds," + DURING + ",3.00",
                "longest_outage_seconds," + DURING + ",3.00", "incorrect_responses," + AFTER + ",1.00",
                "requests_saturated," + AFTER + ",1.00", "unavailable_seconds," + AFTER + ",0.00",
                "recovery_seconds,\"scenario=F1-one-node,design=local\",15.00",
                "rejoin_search_seconds,\"scenario=F1-one-node,design=local\",3.50")
                .forEach(expected -> assertTrue(summary.contains(expected), expected + " in\n" + summary));
        List<String> timeline = Files.readAllLines(run.resolve(AvailabilityTool.TIMELINE));
        assertTrue(timeline.contains("2026-12-09T10:00:11Z,during,0,1,0,1,0,0,0,,,"), String.join("\n", timeline));
        assertTrue(timeline.contains("2026-12-09T10:00:20Z,after,1,0,0,0,1,0,0,,,restore nodes=n3"), String.join("\n", timeline));
        assertTrue(timeline.contains("2026-12-09T10:00:23Z,after,1,0,0,0,0,0,0,,,"), String.join("\n", timeline));
    }

    @Test
    void countsTheRetriesOfTheGatewayAndWhenItsRoutingLeftTheStoppedNodeOut() throws IOException {
        writeFault(RECOVERED_AT);
        writeLoad(List.of(row("10:00:09.000", "10:00:09.001", "query", "200", "1000", "", ""),
                row("10:00:11.000", "10:00:11.001", "query", "200", "1500", "", ""),
                row("10:00:11.500", "10:00:11.501", "query", "200", "1500", "", "")));
        writeManifest(500);
        writeGatewayLog(List.of(
                "routing upstream=query_ready members=10.0.0.11:7000,10.0.0.13:7000 at=2026-12-09T10:00:02.500Z gateway=n1",
                "{\"time\":1765274411.005,\"request_id\":\"request-10:00:11.000\",\"upstream_addr\":\"10.0.0.13:7000, 10.0.0.11:7000\"}",
                "{\"time\":1765274411.505,\"request_id\":\"request-10:00:11.500\",\"upstream_addr\":\"10.0.0.11:7000\"}",
                "routing upstream=query_ready members=10.0.0.11:7000 at=2026-12-09T10:00:16.500Z gateway=n1"));

        assertEquals(0, AvailabilityTool.run(List.of(run.toString())));

        String summary = Files.readString(run.resolve("summary.csv"));
        List.of("gateway_retries," + BEFORE + ",0.00", "gateway_retries," + DURING + ",1.00",
                        "detection_seconds,\"scenario=F1-one-node,design=local\",6.00")
                .forEach(expected -> assertTrue(summary.contains(expected), () -> expected + " in " + summary));
        assertTrue(Files.readAllLines(run.resolve(AvailabilityTool.TIMELINE)).contains("2026-12-09T10:00:11Z,during,2,0,0,0,0,1,0,n1-w1;n3-w1,,"));
    }

    @Test
    void namesTheWorkersOfTheLastRenderOfQueryReadyInEachSecond() throws IOException {
        writeFault(RECOVERED_AT);
        writeLoad(List.of(row("10:00:01.000", "10:00:01.001", "query", "200", "1000", "", ""),
                row("10:00:15.000", "10:00:15.001", "query", "200", "1000", "", ""),
                row("10:00:16.200", "10:00:16.201", "query", "200", "1000", "", "")));
        writeManifest(500);
        writeGatewayLog(List.of(
                "routing upstream=query_ready members=10.0.0.11:7000,10.0.0.13:7000 at=2026-12-09T10:00:02.500Z gateway=n1",
                "routing upstream=query_ready members=10.0.0.11:7000,10.0.0.99:7000 at=2026-12-09T10:00:16.500Z gateway=n1"));

        assertEquals(0, AvailabilityTool.run(List.of(run.toString())));

        List<String> timeline = Files.readAllLines(run.resolve(AvailabilityTool.TIMELINE));
        List.of("2026-12-09T10:00:01Z,before,1,0,0,0,0,0,0,,,", "2026-12-09T10:00:15Z,during,1,0,0,0,0,0,0,n1-w1;n3-w1,,",
                        "2026-12-09T10:00:16Z,during,1,0,0,0,0,0,0,10.0.0.99:7000;n1-w1,,")
                .forEach(expected -> assertTrue(timeline.contains(expected), () -> expected + " in\n" + String.join("\n", timeline)));
    }

    @Test
    void takesARenderOfQueryReadyWithoutMembersAsAnEmptyGroup() throws IOException {
        writeFault(RECOVERED_AT);
        writeLoad(List.of(row("10:00:01.000", "10:00:01.001", "query", "503", "1000", "", ""),
                row("10:00:03.000", "10:00:03.001", "query", "200", "1000", "", "")));
        writeManifest(500);
        writeGatewayLog(List.of(
                "routing upstream=query_ready members=- at=2026-12-09T10:00:00.500Z gateway=n1",
                "routing upstream=query_ready members=10.0.0.11:7000 at=2026-12-09T10:00:02.500Z gateway=n1"));

        assertEquals(0, AvailabilityTool.run(List.of(run.toString())));

        List<String> timeline = Files.readAllLines(run.resolve(AvailabilityTool.TIMELINE));
        List.of("2026-12-09T10:00:01Z,before,0,1,0,0,0,0,0,,,", "2026-12-09T10:00:03Z,before,1,0,0,0,0,0,0,n1-w1,,")
                .forEach(expected -> assertTrue(timeline.contains(expected), () -> expected + " in\n" + String.join("\n", timeline)));
    }

    @Test
    void putsTheConsulStateOfEachInstanceBeforeTheEventsOfEachSecond() throws IOException {
        writeFault(RECOVERED_AT);
        writeLoad(List.of(row("10:00:01.000", "10:00:01.001", "query", "200", "1000", "", ""),
                row("10:00:11.000", "10:00:11.001", "query", "503", "1000", "http_error", "")));
        Files.write(run.resolve(ConsulHealthSeconds.FILE), List.of(ConsulHealthSeconds.HEADER,
                "2026-12-09T10:00:01.200Z,n3-w1,passing,", "2026-12-09T10:00:01.200Z,n1-w1,passing,",
                "2026-12-09T10:00:11.400Z,n1-w1,passing,", "2026-12-09T10:00:11.400Z,n3-w1,critical,"));

        assertEquals(0, AvailabilityTool.run(List.of(run.toString())));

        List<String> timeline = Files.readAllLines(run.resolve(AvailabilityTool.TIMELINE));
        assertTrue(timeline.getFirst().endsWith(",query_ready,consul_health,events"), timeline.getFirst());
        List.of("2026-12-09T10:00:01Z,before,1,0,0,0,0,0,0,,n1-w1:passing;n3-w1:passing,",
                        "2026-12-09T10:00:11Z,during,0,1,0,0,0,0,0,,n1-w1:passing;n3-w1:critical,")
                .forEach(expected -> assertTrue(timeline.contains(expected), () -> expected + " in\n" + String.join("\n", timeline)));
    }

    @Test
    void leavesOutTheRecoveryTimeOfARunThatNeverRecovered() throws IOException {
        writeFault(null);
        writeLoad(List.of(row("10:00:08.000", "10:00:08.001", "query", "200", "1000", "", "")));

        assertEquals(0, AvailabilityTool.run(List.of(run.toString())));

        assertFalse(Files.readString(run.resolve("summary.csv")).contains(AvailabilityTool.RECOVERY_SECONDS));
    }

    @Test
    void refusesARunWhoseLoadDidNotStopCleanly() throws IOException {
        writeFault(RECOVERED_AT);
        Files.writeString(Files.createDirectories(run.resolve("load")).resolve("fault-load.csv"), HEADER + "\n");

        assertEquals(1, AvailabilityTool.run(List.of(run.toString())));
    }

    private void writeFault(Instant recoveredAt) throws IOException {
        Files.writeString(run.resolve(FaultRun.FILE_NAME), TarantinoJson.write(new FaultRun("F1-one-node", "local", "W4",
                List.of("n3"), "stop", true, FAILED_AT, RESTORED_AT, recoveredAt)));
    }

    private void writeManifest(double offsetOfN1Ms) {
        new Manifest("run", null, List.of(), FAILED_AT, null, null, null, Map.of(), null,
                List.of(node("n1", "10.0.0.11", new ClockOffset(offsetOfN1Ms, 1)), node("n3", "10.0.0.13", null)),
                Map.of(), 0, List.of()).writeTo(run);
    }

    private static NodeManifest node(String name, String address, ClockOffset atStart) {
        JsonNode worker = TarantinoJson.mapper().valueToTree(Map.of("worker_id", name + "-w1", "node", name, "host", address, "port", 7000));
        return new NodeManifest(name, address, null, null, Map.of(), null, List.of(worker), atStart, null);
    }

    private void writeGatewayLog(List<String> lines) throws IOException {
        Path file = Files.createDirectories(run.resolve("gateway")).resolve("n1.log.gz");
        try (OutputStream gzip = new GZIPOutputStream(Files.newOutputStream(file))) {
            gzip.write(lines.stream().map(line -> line + System.lineSeparator()).collect(Collectors.joining()).getBytes(StandardCharsets.UTF_8));
        }
    }

    private void writeLoad(List<String> rows) throws IOException {
        Path file = Files.createDirectories(run.resolve("load")).resolve("fault-load.csv.gz");
        try (OutputStream gzip = new GZIPOutputStream(Files.newOutputStream(file))) {
            gzip.write((HEADER + "\n" + String.join("\n", rows) + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String restoredWorkerAnswer(String scheduled) {
        return row(scheduled, scheduled, "query", "200", "8000", "", "").replace(",n1-w1,n1,", ",n3-w1,n3,");
    }

    private static String row(String scheduled, String started, String kind, String status, String latencyMicros,
                              String errorKind, String probe) {
        String day = "2026-12-09T";
        long sequence = Duration.between(LOAD_START, LocalTime.parse(scheduled)).dividedBy(TICK);
        return String.join(",", String.valueOf(sequence), day + scheduled + "Z", started.isEmpty() ? "" : day + started + "Z", day + scheduled + "Z",
                "/documents/love", kind, status, latencyMicros, "request-" + scheduled, "n1-w1", "n1", "1-4", errorKind, probe);
    }
}
