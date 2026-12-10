package org.ulpgc.tarantino.bench.trace;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestCorrelatorTest {

    private static final Instant T0 = Instant.parse("2026-11-21T10:12:00.000Z");

    private final RequestCorrelator correlator = new RequestCorrelator();

    @Test
    void correlatesOneToOneAndRetryRequestsWithoutMultiplyingClientRequests() {
        LoadObservation okLoad = LoadObservation.ok(T0.plusMillis(200), "/documents/love", 12_000L, "req-2", "n1-w1", "n1");
        LoadObservation retriedLoad = LoadObservation.ok(T0.plusMillis(100), "/documents/whale", 24_000L, "req-1", "n2-w1", "n2");

        GatewayAccessEntry okGateway = access(
                T0.plusMillis(200), "req-2", "/documents/love", 200,
                "10.0.0.11:7000", "200", 0.012, "0.010",
                List.of("10.0.0.11:7000"), List.of("200"), List.of("0.010"));
        GatewayAccessEntry retriedGateway = access(
                T0.plusMillis(100), "req-1", "/documents/whale", 200,
                "10.0.0.13:7000, 10.0.0.12:7000", "502, 200", 0.024, "0.002, 0.020",
                List.of("10.0.0.13:7000", "10.0.0.12:7000"), List.of("502", "200"), List.of("0.002", "0.020"));

        RequestCorrelator.CorrelationResult result = correlator.correlate(
                List.of(okLoad, retriedLoad),
                List.of(okGateway, retriedGateway));

        assertEquals(2, result.correlatedRequests().size());
        assertEquals(2, result.allClientObservations().size());
        assertEquals("req-1", result.correlatedRequests().get(0).requestId());
        assertEquals("req-2", result.correlatedRequests().get(1).requestId());

        RequestCorrelator.CorrelatedRequest first = result.correlatedRequests().get(0);
        assertTrue(first.isGatewayRetried());
        assertEquals(RequestCorrelator.RetryStatus.RETRIED, first.retryStatus());
        assertEquals(Optional.of("10.0.0.12:7000"), first.finalUpstreamAddr());
        assertEquals(200, first.gateway().finalStatus());

        RequestCorrelator.CorrelatedRequest second = result.correlatedRequests().get(1);
        assertFalse(second.isGatewayRetried());
        assertEquals(RequestCorrelator.RetryStatus.NOT_RETRIED, second.retryStatus());
        assertEquals(Optional.of("10.0.0.11:7000"), second.finalUpstreamAddr());

        assertEquals(1, result.retriedRequests().size());
        assertEquals("req-1", result.retriedRequests().getFirst().requestId());
        assertTrue(result.failedClientRequests().isEmpty());
        assertTrue(result.unmatchedLoadObservations().isEmpty());
        assertTrue(result.unmatchedGatewayEntries().isEmpty());
        assertTrue(result.duplicateRecords().isEmpty());
    }

    @Test
    void handlesClientErrorsTimeoutsConnectionErrorsAnd499SeparatelyWithoutHeuristicMatching() {
        LoadObservation http503 = LoadObservation.httpError(
                T0.plusMillis(100), "/documents/love", 503, 5_000L, "req-503", null, null);
        LoadObservation timeout = LoadObservation.timeout(
                T0.plusMillis(200), "/documents/whale", OptionalLong.of(2_000_000L));
        LoadObservation connErr = LoadObservation.connectionError(
                T0.plusMillis(300), "/documents/time", OptionalLong.empty());

        GatewayAccessEntry gw503 = access(
                T0.plusMillis(100), "req-503", "/documents/love", 503,
                "10.0.0.13:7000 : -", "502 : -", 0.005, "0.004 : -",
                List.of("10.0.0.13:7000"), List.of("502"), List.of("0.004"));
        GatewayAccessEntry gw499 = access(
                T0.plusMillis(200), "req-499", "/documents/whale", 499,
                "10.0.0.13:7000", "-", 2.001, "2.001",
                List.of("10.0.0.13:7000"), List.of(), List.of("2.001"));

        RequestCorrelator.CorrelationResult result = correlator.correlate(
                List.of(connErr, timeout, http503),
                List.of(gw499, gw503));

        assertEquals(1, result.correlatedRequests().size());
        assertEquals("req-503", result.correlatedRequests().getFirst().requestId());

        assertEquals(2, result.unmatchedLoadObservations().size());
        assertEquals(LoadObservation.ErrorKind.TIMEOUT, result.unmatchedLoadObservations().get(0).errorKind());
        assertTrue(result.unmatchedLoadObservations().get(0).status().isEmpty());
        assertEquals(LoadObservation.ErrorKind.CONNECTION_ERROR, result.unmatchedLoadObservations().get(1).errorKind());
        assertTrue(result.unmatchedLoadObservations().get(1).status().isEmpty());

        assertEquals(1, result.unmatchedGatewayEntries().size());
        assertEquals("req-499", result.unmatchedGatewayEntries().getFirst().requestId());
        assertEquals(1, result.clientAbortedGatewayEntries().size());
        assertEquals(499, result.clientAbortedGatewayEntries().getFirst().status());

        assertEquals(3, result.failedClientRequests().size());
        assertEquals(1, result.httpErrorClientRequests().size());
        assertEquals(1, result.timeoutClientRequests().size());
        assertEquals(1, result.connectionErrorClientRequests().size());
    }

    @Test
    void preservesUnmatchedEntriesFromBothSidesAndFlagsInconsistentUpstreamLists() {
        LoadObservation loadOnly = LoadObservation.ok(T0.plusMillis(50), "/documents/a", 8_000L, "req-load-only", "n1-w1", "n1");
        LoadObservation loadInconsistent = LoadObservation.httpError(
                T0.plusMillis(150), "/documents/b", 503, 9_000L, "req-inc", null, null);

        GatewayAccessEntry gatewayOnly = access(
                T0.plusMillis(80), "req-gw-only", "/documents/c", 200,
                "10.0.0.11:7000", "200", 0.005, "0.004",
                List.of("10.0.0.11:7000"), List.of("200"), List.of("0.004"));
        GatewayAccessEntry gatewayInconsistent = access(
                T0.plusMillis(150), "req-inc", "/documents/b", 503,
                "10.0.0.13:7000, 10.0.0.14:7000", "502", 0.009, "0.002, 0.006",
                List.of("10.0.0.13:7000", "10.0.0.14:7000"), List.of("502"), List.of("0.002", "0.006"));

        RequestCorrelator.CorrelationResult result = correlator.correlate(
                List.of(loadInconsistent, loadOnly),
                List.of(gatewayInconsistent, gatewayOnly));

        assertEquals(1, result.correlatedRequests().size());
        RequestCorrelator.CorrelatedRequest inc = result.correlatedRequests().getFirst();
        assertEquals("req-inc", inc.requestId());
        assertEquals(RequestCorrelator.RetryStatus.INCONSISTENT, inc.retryStatus());
        assertFalse(inc.isGatewayRetried());
        assertTrue(inc.hasInconsistentUpstreamLists());
        assertTrue(result.retriedRequests().isEmpty());
        assertEquals(1, result.inconsistentUpstreamRequests().size());

        assertEquals(1, result.unmatchedLoadObservations().size());
        assertEquals(Optional.of("req-load-only"), result.unmatchedLoadObservations().getFirst().requestId());
        assertEquals(1, result.unmatchedGatewayEntries().size());
        assertEquals("req-gw-only", result.unmatchedGatewayEntries().getFirst().requestId());
    }

    @Test
    void deduplicatesExactDuplicatesAndFlagsIncompatibleDuplicateConflictsAsAmbiguous() {
        LoadObservation exactLoad = LoadObservation.ok(T0.plusMillis(100), "/documents/a", 7_000L, "req-dup-exact", "n1-w1", "n1");
        GatewayAccessEntry exactGateway = access(
                T0.plusMillis(100), "req-dup-exact", "/documents/a", 200,
                "10.0.0.11:7000", "200", 0.007, "0.005",
                List.of("10.0.0.11:7000"), List.of("200"), List.of("0.005"));

        LoadObservation conflictLoad = LoadObservation.ok(T0.plusMillis(200), "/documents/b", 10_000L, "req-conflict", "n1-w1", "n1");
        GatewayAccessEntry conflictGw1 = access(
                T0.plusMillis(200), "req-conflict", "/documents/b", 200,
                "10.0.0.11:7000", "200", 0.010, "0.008",
                List.of("10.0.0.11:7000"), List.of("200"), List.of("0.008"));
        GatewayAccessEntry conflictGw2 = access(
                T0.plusMillis(205), "req-conflict", "/documents/b", 503,
                "10.0.0.13:7000", "503", 0.015, "0.013",
                List.of("10.0.0.13:7000"), List.of("503"), List.of("0.013"));

        RequestCorrelator.CorrelationResult result = correlator.correlate(
                List.of(exactLoad, exactLoad, conflictLoad),
                List.of(exactGateway, exactGateway, conflictGw1, conflictGw2));

        assertEquals(1, result.correlatedRequests().size());
        assertEquals("req-dup-exact", result.correlatedRequests().getFirst().requestId());
        assertTrue(result.unmatchedLoadObservations().isEmpty());
        assertTrue(result.unmatchedGatewayEntries().isEmpty());

        assertEquals(2, result.duplicateRecords().size());
        assertEquals("req-conflict", result.duplicateRecords().get(0).requestId());
        assertEquals(RequestCorrelator.DuplicateKind.INCOMPATIBLE_CONFLICT, result.duplicateRecords().get(0).kind());
        assertTrue(result.duplicateRecords().get(0).isAmbiguous());

        assertEquals("req-dup-exact", result.duplicateRecords().get(1).requestId());
        assertEquals(RequestCorrelator.DuplicateKind.EXACT_DUPLICATE, result.duplicateRecords().get(1).kind());
        assertFalse(result.duplicateRecords().get(1).isAmbiguous());

        assertTrue(result.hasAmbiguousDuplicates());
        assertEquals(1, result.ambiguousRecords().size());
        assertEquals("req-conflict", result.ambiguousRecords().getFirst().requestId());
    }

    private static GatewayAccessEntry access(
            Instant time,
            String requestId,
            String uri,
            int status,
            String rawAddr,
            String rawStatus,
            double requestTime,
            String rawRespTime,
            List<String> addrs,
            List<String> statuses,
            List<String> respTimes) {
        return new GatewayAccessEntry(
                time, requestId, "GET", uri, status,
                rawAddr, rawStatus, requestTime, rawRespTime,
                addrs, statuses, respTimes);
    }
}
