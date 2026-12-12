package org.ulpgc.tarantino.bench.trace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GatewayLogParserTest {

    private final GatewayLogParser parser = new GatewayLogParser();

    @Test
    void parsesNormalNginxAccessJsonAndExactMsecTimestamp() {
        String line = """
                {"time":1763719920.481,"request_id":"req-001","method":"GET","uri":"/documents/pride+prejudice","status":200,"upstream_addr":"10.0.0.11:7000","upstream_status":"200","request_time":0.015,"upstream_response_time":"0.012"}""";

        GatewayLogParser.LineOutcome outcome = parser.parseLine(line);
        GatewayLogParser.AccessOutcome access = assertInstanceOf(GatewayLogParser.AccessOutcome.class, outcome);
        GatewayAccessEntry entry = access.entry();

        assertEquals(Instant.ofEpochSecond(1763719920L, 481_000_000L), entry.time());
        assertEquals("req-001", entry.requestId());
        assertEquals("GET", entry.method());
        assertEquals("/documents/pride+prejudice", entry.uri());
        assertEquals(200, entry.status());
        assertEquals(200, entry.finalStatus());
        assertEquals("10.0.0.11:7000", entry.rawUpstreamAddr());
        assertEquals("200", entry.rawUpstreamStatus());
        assertEquals(0.015, entry.requestTimeSeconds(), 1e-9);
        assertEquals("0.012", entry.rawUpstreamResponseTime());
        assertEquals(1, entry.upstreamAttemptCount());
        assertFalse(entry.retried());
        assertTrue(entry.hasUpstream());
        assertFalse(entry.hasNoUpstream());
        assertEquals(Optional.of("10.0.0.11:7000"), entry.firstUpstreamAddr());
        assertEquals(Optional.of("10.0.0.11:7000"), entry.finalUpstreamAddr());
        assertEquals(Optional.of("200"), entry.finalUpstreamStatus());
        assertFalse(entry.clientAborted());
        assertFalse(entry.hadInternalRedirect());
        assertTrue(entry.hasConsistentUpstreamLists());
    }

    @Test
    void parsesRetryAcrossMultipleUpstreamsAndDistinguishesFirstFromFinalUpstream() {
        String line = """
                {"time":1763719921.005,"request_id":"req-retry","method":"GET","uri":"/documents/love","status":200,"upstream_addr":"10.0.0.13:7000, 10.0.0.11:7000","upstream_status":"502, 200","request_time":0.025,"upstream_response_time":"0.002, 0.021"}""";

        GatewayAccessEntry entry = assertInstanceOf(GatewayLogParser.AccessOutcome.class, parser.parseLine(line)).entry();

        assertEquals(Instant.ofEpochSecond(1763719921L, 5_000_000L), entry.time());
        assertEquals(2, entry.upstreamAttemptCount());
        assertTrue(entry.retried());
        assertEquals(List.of("10.0.0.13:7000", "10.0.0.11:7000"), entry.upstreamAddrs());
        assertEquals(List.of("502", "200"), entry.upstreamStatuses());
        assertEquals(List.of("0.002", "0.021"), entry.upstreamResponseTimes());
        assertEquals(Optional.of("10.0.0.13:7000"), entry.firstUpstreamAddr());
        assertEquals(Optional.of("10.0.0.11:7000"), entry.finalUpstreamAddr());
        assertEquals(Optional.of("200"), entry.finalUpstreamStatus());
        assertEquals(200, entry.finalStatus());
        assertFalse(entry.hadInternalRedirect());
        assertTrue(entry.hasConsistentUpstreamLists());
    }

    @Test
    void parsesInternalRedirectSeparatorWithAndWithoutSecondUpstreamGroup() {
        String errorPageRedirect = """
                {"time":1763719922.100,"request_id":"req-redir-1","method":"GET","uri":"/search?q=love","status":503,"upstream_addr":"10.0.0.13:7000 : -","upstream_status":"502 : -","request_time":0.004,"upstream_response_time":"0.003 : -"}""";
        String multiGroupRedirect = """
                {"time":1763719922.200,"request_id":"req-redir-2","method":"GET","uri":"/search?q=love","status":200,"upstream_addr":"10.0.0.13:7000 : 10.0.0.12:7000","upstream_status":"502 : 200","request_time":0.019,"upstream_response_time":"0.002 : 0.016"}""";

        GatewayAccessEntry first = assertInstanceOf(
                GatewayLogParser.AccessOutcome.class, parser.parseLine(errorPageRedirect)).entry();
        assertTrue(first.hadInternalRedirect());
        assertEquals(1, first.upstreamAttemptCount());
        assertFalse(first.retried());
        assertEquals(Optional.of("10.0.0.13:7000"), first.finalUpstreamAddr());
        assertEquals(Optional.of("502"), first.finalUpstreamStatus());
        assertEquals(503, first.finalStatus());
        assertTrue(first.hasConsistentUpstreamLists());

        GatewayAccessEntry second = assertInstanceOf(
                GatewayLogParser.AccessOutcome.class, parser.parseLine(multiGroupRedirect)).entry();
        assertTrue(second.hadInternalRedirect());
        assertEquals(2, second.upstreamAttemptCount());
        assertTrue(second.retried());
        assertEquals(Optional.of("10.0.0.13:7000"), second.firstUpstreamAddr());
        assertEquals(Optional.of("10.0.0.12:7000"), second.finalUpstreamAddr());
        assertEquals(Optional.of("200"), second.finalUpstreamStatus());
        assertTrue(second.hasConsistentUpstreamLists());
    }

    @Test
    void parsesEmptyUpstreamDashUpstreamAndClientAbort499() {
        String emptyUpstream = """
                {"time":1763719923.000,"request_id":"req-404","method":"GET","uri":"/missing","status":404,"upstream_addr":"","upstream_status":"","request_time":0.000,"upstream_response_time":""}""";
        String dashUpstream = """
                {"time":1763719923.500,"request_id":"req-503","method":"GET","uri":"/documents/love","status":503,"upstream_addr":"-","upstream_status":"-","request_time":0.001,"upstream_response_time":"-"}""";
        String aborted = """
                {"time":1763719924.999,"request_id":"req-499","method":"GET","uri":"/documents/whale","status":499,"upstream_addr":"10.0.0.13:7000","upstream_status":"-","request_time":2.001,"upstream_response_time":"2.001"}""";

        GatewayAccessEntry empty = assertInstanceOf(
                GatewayLogParser.AccessOutcome.class, parser.parseLine(emptyUpstream)).entry();
        assertTrue(empty.hasNoUpstream());
        assertFalse(empty.hasUpstream());
        assertEquals(0, empty.upstreamAttemptCount());
        assertEquals(Optional.empty(), empty.finalUpstreamAddr());
        assertFalse(empty.clientAborted());

        GatewayAccessEntry dash = assertInstanceOf(
                GatewayLogParser.AccessOutcome.class, parser.parseLine(dashUpstream)).entry();
        assertTrue(dash.hasNoUpstream());
        assertEquals(0, dash.upstreamAttemptCount());
        assertEquals(Optional.empty(), dash.finalUpstreamAddr());
        assertEquals(503, dash.finalStatus());

        GatewayAccessEntry clientAbort = assertInstanceOf(
                GatewayLogParser.AccessOutcome.class, parser.parseLine(aborted)).entry();
        assertEquals(499, clientAbort.status());
        assertEquals(499, clientAbort.finalStatus());
        assertTrue(clientAbort.clientAborted());
        assertEquals(1, clientAbort.upstreamAttemptCount());
        assertEquals(Optional.of("10.0.0.13:7000"), clientAbort.finalUpstreamAddr());
        assertEquals(Optional.empty(), clientAbort.finalUpstreamStatus());
    }

    @Test
    void preservesInconsistentUpstreamListsWithoutFabricatingAttempts() {
        String inconsistent = """
                {"time":1763719925.250,"request_id":"req-inconsistent","method":"GET","uri":"/documents/time","status":503,"upstream_addr":"10.0.0.13:7000, 10.0.0.14:7000","upstream_status":"502","request_time":0.010,"upstream_response_time":"0.002, 0.007"}""";

        GatewayAccessEntry entry = assertInstanceOf(
                GatewayLogParser.AccessOutcome.class, parser.parseLine(inconsistent)).entry();

        assertEquals(2, entry.upstreamAttemptCount());
        assertEquals(List.of("10.0.0.13:7000", "10.0.0.14:7000"), entry.upstreamAddrs());
        assertEquals(List.of("502"), entry.upstreamStatuses());
        assertEquals(List.of("0.002", "0.007"), entry.upstreamResponseTimes());
        assertFalse(entry.hasConsistentUpstreamLists());
        assertEquals("502", entry.rawUpstreamStatus());
        assertEquals(Optional.of("10.0.0.14:7000"), entry.finalUpstreamAddr());
    }

    @Test
    void parsesRoutingLinesWithMultipleSingleEmptyMembersAndBothTimestampPrecisions() {
        String multiMillis = "routing upstream=query_ready members=10.0.0.11:7000,10.0.0.12:7000,10.0.0.14:7000 at=2026-11-21T10:12:00.123Z gateway=n1";
        String singleSeconds = "routing upstream=query_ready members=10.0.0.11:7000 at=2026-11-21T10:12:05Z gateway=n1";
        String empty = "routing upstream=query_ready members=- at=2026-11-21T10:12:10.000Z gateway=n2";

        GatewayRoutingEntry multiEntry = assertInstanceOf(
                GatewayLogParser.RoutingOutcome.class, parser.parseLine(multiMillis)).entry();
        assertEquals("query_ready", multiEntry.upstream());
        assertEquals(List.of("10.0.0.11:7000", "10.0.0.12:7000", "10.0.0.14:7000"), multiEntry.members());
        assertEquals(Instant.parse("2026-11-21T10:12:00.123Z"), multiEntry.at());
        assertEquals("n1", multiEntry.gateway());
        assertFalse(multiEntry.isEmpty());
        assertTrue(multiEntry.containsMember("10.0.0.12:7000"));
        assertThrows(UnsupportedOperationException.class, () -> multiEntry.members().add("10.0.0.15:7000"));

        GatewayRoutingEntry singleEntry = assertInstanceOf(
                GatewayLogParser.RoutingOutcome.class, parser.parseLine(singleSeconds)).entry();
        assertEquals(List.of("10.0.0.11:7000"), singleEntry.members());
        assertEquals(Instant.parse("2026-11-21T10:12:05Z"), singleEntry.at());

        GatewayRoutingEntry emptyEntry = assertInstanceOf(
                GatewayLogParser.RoutingOutcome.class, parser.parseLine(empty)).entry();
        assertTrue(emptyEntry.isEmpty());
        assertEquals(List.of(), emptyEntry.members());
        assertEquals("n2", emptyEntry.gateway());
    }

    @Test
    void handlesDockerPrefixesIrrelevantLinesMalformedRecordsAndGzipStreaming(@TempDir Path tempDir) throws IOException {
        Path gzFile = tempDir.resolve("n1.log.gz");
        List<String> rawLines = List.of(
                "gateway-1  | 2026-11-21T10:11:59.001234567Z 2026/11/21 10:11:59 [INFO] consul-template v0.41.4",
                "gateway-1  | 2026-11-21T10:12:00.123456789Z routing upstream=query_ready members=10.0.0.11:7000,10.0.0.12:7000 at=2026-11-21T10:12:00.123Z gateway=n1",
                "gateway-1  | 2026-11-21T10:12:00.481000000Z {\"time\":1763719920.481,\"request_id\":\"req-gz-1\",\"method\":\"GET\",\"uri\":\"/documents/whale\",\"status\":200,\"upstream_addr\":\"10.0.0.11:7000\",\"upstream_status\":\"200\",\"request_time\":0.011,\"upstream_response_time\":\"0.009\"}",
                "2026-11-21T10:12:01.000Z {\"time\":1763719921.000,\"request_id\":\"broken-json",
                "2026-11-21T10:12:02.000Z routing upstream=query_ready members=10.0.0.11:7000 at=not-an-instant gateway=n1",
                "2026/11/21 10:12:03 [warn] 12#12: *5 upstream temporarily disabled while connecting",
                "routing notice without structured fields",
                ""
        );

        try (GZIPOutputStream gzip = new GZIPOutputStream(Files.newOutputStream(gzFile));
             Writer writer = new OutputStreamWriter(gzip, StandardCharsets.UTF_8)) {
            for (String line : rawLines) {
                writer.write(line);
                writer.write('\n');
            }
        }

        List<GatewayAccessEntry> streamedAccess = new ArrayList<>();
        List<GatewayRoutingEntry> streamedRouting = new ArrayList<>();
        List<GatewayLogParser.MalformedRecord> streamedMalformed = new ArrayList<>();

        GatewayLogParser.ParseSummary summary = parser.parseFile(
                gzFile, streamedAccess::add, streamedRouting::add, streamedMalformed::add);

        assertEquals(8L, summary.totalLines());
        assertEquals(1L, summary.accessCount());
        assertEquals(1L, summary.routingCount());
        assertEquals(4L, summary.ignoredCount());
        assertEquals(2L, summary.malformedCount());

        assertEquals(1, streamedAccess.size());
        assertEquals("req-gz-1", streamedAccess.getFirst().requestId());
        assertEquals(1, streamedRouting.size());
        assertEquals(List.of("10.0.0.11:7000", "10.0.0.12:7000"), streamedRouting.getFirst().members());

        assertEquals(2, streamedMalformed.size());
        assertEquals(4L, streamedMalformed.get(0).lineNumber());
        assertEquals("access", streamedMalformed.get(0).kind());
        assertEquals(5L, streamedMalformed.get(1).lineNumber());
        assertEquals("routing", streamedMalformed.get(1).kind());

        GatewayLogParser.ParseResult collected = parser.parseFile(gzFile);
        assertEquals(streamedAccess, collected.accessEntries());
        assertEquals(streamedRouting, collected.routingEntries());
        assertEquals(streamedMalformed, collected.malformedRecords());
        assertEquals(summary, collected.summary());
    }
}
