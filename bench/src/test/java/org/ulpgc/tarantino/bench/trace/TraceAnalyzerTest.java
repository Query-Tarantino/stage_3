package org.ulpgc.tarantino.bench.trace;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TraceAnalyzerTest {

    private static final Instant T0 = Instant.parse("2026-11-21T10:12:00.000Z");
    private static final Map<String, String> ENDPOINTS = Map.of(
            "n1-w1", "10.0.0.11:7000",
            "n2-w1", "10.0.0.12:7000",
            "n3-w1", "10.0.0.13:7000",
            "n4-w1", "10.0.0.14:7000");

    private final RequestCorrelator correlator = new RequestCorrelator();
    private final TraceAnalyzer analyzer = new TraceAnalyzer();

    @Test
    void analyzesJoinLeaveRecoverRoleMoveAndExcludesUncountedCleanup() {
        TraceCaseInput join = TraceCaseInput.singleCommand(
                TraceCaseInput.CaseKind.JOIN, 1, true, "n4-w1", Optional.empty(),
                T0,
                Optional.of(T0.plusMillis(1_000)),
                Optional.of(T0.plusMillis(3_500)),
                Optional.of(T0.plusSeconds(10)));

        TraceCaseInput leave = TraceCaseInput.singleCommand(
                TraceCaseInput.CaseKind.LEAVE, 1, true, "n3-w1", Optional.empty(),
                T0.plusSeconds(20),
                Optional.empty(),
                Optional.empty(),
                Optional.of(T0.plusSeconds(30)));

        TraceCaseInput recover = TraceCaseInput.singleCommand(
                TraceCaseInput.CaseKind.RECOVER, 1, true, "n3-w1", Optional.empty(),
                T0.plusSeconds(40),
                Optional.of(T0.plusSeconds(41)),
                Optional.of(T0.plusSeconds(43)),
                Optional.of(T0.plusSeconds(50)));

        TraceCaseInput roleMove = TraceCaseInput.roleMove(
                1, true, "n2-w1", Optional.empty(),
                T0.plusSeconds(60),
                Optional.of(T0.plusSeconds(65)),
                Optional.of(T0.plusSeconds(67)),
                Optional.of(T0.plusSeconds(75)));

        TraceCaseInput cleanupN4 = TraceCaseInput.singleCommand(
                TraceCaseInput.CaseKind.LEAVE, 1, false, "n4-w1", Optional.empty(),
                T0.plusSeconds(80),
                Optional.empty(),
                Optional.empty(),
                Optional.of(T0.plusSeconds(90)));

        List<GatewayRoutingEntry> routing = List.of(
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000", "10.0.0.12:7000", "10.0.0.13:7000", "10.0.0.14:7000"),
                        T0.plusMillis(4_500), "n1"),
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000", "10.0.0.12:7000", "10.0.0.13:7000", "10.0.0.14:7000"),
                        T0.plusMillis(4_600), "n2"),
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000", "10.0.0.12:7000", "10.0.0.14:7000"),
                        T0.plusSeconds(23), "n1"),
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000", "10.0.0.12:7000", "10.0.0.13:7000", "10.0.0.14:7000"),
                        T0.plusSeconds(45), "n1"),
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000", "10.0.0.13:7000", "10.0.0.14:7000"),
                        T0.plusSeconds(62), "n1"),
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000", "10.0.0.12:7000", "10.0.0.13:7000", "10.0.0.14:7000"),
                        T0.plusSeconds(68), "n1"),
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000", "10.0.0.12:7000", "10.0.0.13:7000"),
                        T0.plusSeconds(89), "n1")
        );

        List<HealthObservation> health = List.of(
                HealthObservation.of(T0.plusMillis(4_000), "n4-w1", "10.0.0.14", 7000, HealthObservation.State.PASSING),
                HealthObservation.of(T0.plusMillis(22_500), "n3-w1", "10.0.0.13", 7000, HealthObservation.State.CRITICAL),
                HealthObservation.of(T0.plusSeconds(44), "n3-w1", "10.0.0.13", 7000, HealthObservation.State.PASSING),
                HealthObservation.of(T0.plusSeconds(61), "n2-w1", "10.0.0.12", 7000, HealthObservation.State.CRITICAL),
                HealthObservation.of(T0.plusMillis(67_500), "n2-w1", "10.0.0.12", 7000, HealthObservation.State.PASSING)
        );

        List<RoleEvent> roles = List.of(
                new RoleEvent("query", RoleEvent.State.STARTING, RoleEvent.State.ACTIVE, 1L, T0.plusSeconds(3), "n4-w1", "n4"),
                new RoleEvent("query", RoleEvent.State.STARTING, RoleEvent.State.ACTIVE, 1L, T0.plusSeconds(42), "n3-w1", "n3"),
                new RoleEvent("query", RoleEvent.State.ACTIVE, RoleEvent.State.STOPPING, 2L, T0.plusMillis(60_500), "n2-w1", "n2"),
                new RoleEvent("query", RoleEvent.State.STARTING, RoleEvent.State.ACTIVE, 3L, T0.plusSeconds(66), "n2-w1", "n2")
        );

        LoadObservation firstJoinReq = LoadObservation.ok(T0.plusSeconds(5), "/documents/love", 10_000L, "req-join-1", "n4-w1", "n4");
        LoadObservation leaveRetriedOk = LoadObservation.ok(T0.plusSeconds(21), "/documents/love", 18_000L, "req-leave-retry", "n1-w1", "n1");
        LoadObservation leaveFailed503 = LoadObservation.httpError(T0.plusMillis(21_500), "/documents/love", 503, 5_000L, "req-leave-503", null, null);
        LoadObservation leaveTimeout = LoadObservation.timeout(T0.plusSeconds(22), "/documents/whale", OptionalLong.of(2_000_000L));
        LoadObservation cleanupFailed = LoadObservation.httpError(T0.plusSeconds(82), "/documents/love", 503, 4_000L, "req-cleanup-503", null, null);
        LoadObservation roleRejoinReq = LoadObservation.ok(T0.plusSeconds(69), "/documents/love", 11_000L, "req-role-ok", "n2-w1", "n2");

        GatewayAccessEntry gwJoin = access(T0.plusSeconds(5), "req-join-1", 200,
                "10.0.0.14:7000", "200", "0.008", List.of("10.0.0.14:7000"), List.of("200"), List.of("0.008"));
        GatewayAccessEntry gwLeaveRetry = access(T0.plusSeconds(21), "req-leave-retry", 200,
                "10.0.0.13:7000, 10.0.0.11:7000", "502, 200", "0.001, 0.015",
                List.of("10.0.0.13:7000", "10.0.0.11:7000"), List.of("502", "200"), List.of("0.001", "0.015"));
        GatewayAccessEntry gwLeave503 = access(T0.plusMillis(21_500), "req-leave-503", 503,
                "10.0.0.13:7000", "503", "0.004", List.of("10.0.0.13:7000"), List.of("503"), List.of("0.004"));
        GatewayAccessEntry gwCleanup503 = access(T0.plusSeconds(82), "req-cleanup-503", 503,
                "10.0.0.14:7000", "503", "0.003", List.of("10.0.0.14:7000"), List.of("503"), List.of("0.003"));
        GatewayAccessEntry gwRoleRejoin = access(T0.plusSeconds(69), "req-role-ok", 200,
                "10.0.0.12:7000", "200", "0.009", List.of("10.0.0.12:7000"), List.of("200"), List.of("0.009"));

        TraceAnalyzer.TraceAnalysisResult result = analyzer.analyze(new TraceAnalyzer.AnalysisInput(
                List.of(join, leave, recover, roleMove, cleanupN4),
                RoutingTimeline.of(routing, ClockAdjustment.empty()),
                correlator.correlate(
                        List.of(firstJoinReq, leaveRetriedOk, leaveFailed503, leaveTimeout, cleanupFailed, roleRejoinReq),
                        List.of(gwJoin, gwLeaveRetry, gwLeave503, gwCleanup503, gwRoleRejoin)),
                health,
                roles,
                List.of(),
                ENDPOINTS,
                ClockAdjustment.empty(),
                Optional.of("n1")));

        assertEquals(5, result.caseAnalyses().size());

        TraceAnalyzer.CaseAnalysis joinResult = result.caseAnalyses().get(0);
        assertEquals(4.5, joinResult.joinPropagationSeconds().orElseThrow(), 1e-6);
        assertEquals(3.5, joinResult.joinReadySeconds().orElseThrow(), 1e-6);
        assertEquals(1L, joinResult.events().stream().filter(e -> e.eventType() == TraceEvent.EventType.ROUTING_ADDED).count());
        assertTrue(joinResult.events().stream().anyMatch(e -> e.eventType() == TraceEvent.EventType.FIRST_ROUTED_REQUEST));

        TraceAnalyzer.CaseAnalysis leaveResult = result.caseAnalyses().get(1);
        assertEquals(3.0, leaveResult.leavePropagationSeconds().orElseThrow(), 1e-6);
        assertEquals(2L, leaveResult.requestsFailedWhileLeaving().orElseThrow());
        assertEquals(1L, leaveResult.requestsRetried().orElseThrow());
        assertEquals(2L, leaveResult.requestsFailed().orElseThrow());

        TraceAnalyzer.CaseAnalysis recoverResult = result.caseAnalyses().get(2);
        assertEquals(5.0, recoverResult.recoverPropagationSeconds().orElseThrow(), 1e-6);

        TraceAnalyzer.CaseAnalysis roleMoveResult = result.caseAnalyses().get(3);
        assertEquals(2.0, roleMoveResult.leavePropagationSeconds().orElseThrow(), 1e-6);
        assertEquals(3.0, roleMoveResult.roleRejoinPropagationSeconds().orElseThrow(), 1e-6);
        assertFalse(roleMoveResult.events().stream().anyMatch(e -> e.eventType() == TraceEvent.EventType.HEALTH_OK));
        assertTrue(roleMoveResult.events().stream().anyMatch(e -> e.eventType() == TraceEvent.EventType.ROUTING_REMOVED));
        assertTrue(roleMoveResult.events().stream().anyMatch(e -> e.eventType() == TraceEvent.EventType.ROUTING_ADDED));

        TraceAnalyzer.CaseAnalysis cleanupResult = result.caseAnalyses().get(4);
        assertFalse(cleanupResult.input().counted());
        assertEquals(9.0, cleanupResult.leavePropagationSeconds().orElseThrow(), 1e-6);
        assertTrue(result.events().stream().anyMatch(e -> !e.counted() && e.instance().equals("n4-w1")));

        assertEquals(3.0, result.aggregatedMetrics().leavePropagationSeconds().orElseThrow().mean(), 1e-6);
        assertEquals(1, result.aggregatedMetrics().leavePropagationSeconds().orElseThrow().count());
        assertEquals(2.0, result.aggregatedMetrics().requestsFailedByCase().get(TraceCaseInput.CaseKind.LEAVE).orElseThrow().mean(), 1e-6);
    }

    @Test
    void surfacesMissingRoutingMissingReadinessAndUnresolvableEndpointWithoutFalseZeros() {
        TraceCaseInput missingRoutingAndReady = TraceCaseInput.singleCommand(
                TraceCaseInput.CaseKind.JOIN, 1, true, "n4-w1", Optional.of("10.0.0.14:7000"),
                T0,
                Optional.of(T0.plusSeconds(1)),
                Optional.empty(),
                Optional.of(T0.plusSeconds(10)));

        TraceCaseInput unresolvableInstance = TraceCaseInput.singleCommand(
                TraceCaseInput.CaseKind.LEAVE, 1, true, "n9-w1", Optional.empty(),
                T0.plusSeconds(20),
                Optional.empty(),
                Optional.empty(),
                Optional.of(T0.plusSeconds(30)));

        List<HealthObservation> health = List.of(
                HealthObservation.of(T0.plusSeconds(2), "n4-w1", "10.0.0.14", 7000, HealthObservation.State.PASSING));

        TraceAnalyzer.TraceAnalysisResult result = analyzer.analyze(new TraceAnalyzer.AnalysisInput(
                List.of(missingRoutingAndReady, unresolvableInstance),
                RoutingTimeline.empty(),
                correlator.correlate(List.of(), List.of()),
                health,
                List.of(),
                List.of(),
                ENDPOINTS,
                ClockAdjustment.empty(),
                Optional.of("n1")));

        TraceAnalyzer.CaseAnalysis joinResult = result.caseAnalyses().get(0);
        assertTrue(joinResult.joinPropagationSeconds().isUnavailable());
        assertEquals(MetricValue.UnavailableReason.MISSING_EVENT, joinResult.joinPropagationSeconds().unavailableReason().orElseThrow());
        assertTrue(joinResult.joinReadySeconds().isUnavailable());
        assertEquals(MetricValue.UnavailableReason.MISSING_EVENT, joinResult.joinReadySeconds().unavailableReason().orElseThrow());

        TraceAnalyzer.CaseAnalysis leaveResult = result.caseAnalyses().get(1);
        assertTrue(leaveResult.resolvedEndpoint().isEmpty());
        assertEquals(MetricValue.UnavailableReason.UNRESOLVABLE_INSTANCE, leaveResult.leavePropagationSeconds().unavailableReason().orElseThrow());
        assertEquals(MetricValue.UnavailableReason.UNRESOLVABLE_INSTANCE, leaveResult.requestsFailedWhileLeaving().unavailableReason().orElseThrow());
        assertEquals(1, result.diagnostics().size());
        assertEquals(MetricValue.UnavailableReason.UNRESOLVABLE_INSTANCE, result.diagnostics().getFirst().reason());

        assertEquals(MetricValue.UnavailableReason.INSUFFICIENT_DATA,
                result.aggregatedMetrics().joinPropagationSeconds().unavailableReason().orElseThrow());
        assertEquals(MetricValue.UnavailableReason.INSUFFICIENT_DATA,
                result.aggregatedMetrics().joinReadySeconds().unavailableReason().orElseThrow());
    }

    @Test
    void appliesPositiveAndNegativeClockOffsetsOnceAndKeepsEqualTimestampOrderingDeterministic() {
        ClockAdjustment adjustment = ClockAdjustment.of(Map.of(
                "n1", Duration.ofMillis(500),
                "n4", Duration.ofMillis(-300)));

        TraceCaseInput join = TraceCaseInput.singleCommand(
                TraceCaseInput.CaseKind.JOIN, 1, true, "n4-w1", Optional.of("10.0.0.14:7000"),
                T0,
                Optional.of(T0.plusMillis(1_000)),
                Optional.of(T0.plusMillis(2_000)),
                Optional.of(T0.plusSeconds(10)));

        List<GatewayRoutingEntry> rawRouting = List.of(
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000", "10.0.0.14:7000"),
                        T0.plusMillis(3_500), "n1"),
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000", "10.0.0.14:7000"),
                        T0.plusMillis(3_000), "n2")
        );

        RoleEvent n4Role = new RoleEvent(
                "query", RoleEvent.State.STARTING, RoleEvent.State.ACTIVE, 1L,
                T0.plusMillis(1_700), "n4-w1", "n4");

        RoutingTimeline timeline = RoutingTimeline.of(rawRouting, adjustment);
        assertEquals(Instant.parse("2026-11-21T10:12:03.000Z"), timeline.entries().get(0).operatorInstant());
        assertEquals("n1", timeline.entries().get(0).entry().gateway());
        assertEquals("n2", timeline.entries().get(1).entry().gateway());
        assertEquals(Optional.of(true), timeline.isMemberAt("n1", "10.0.0.14:7000", T0.plusMillis(3_000)));
        assertEquals(Optional.empty(), timeline.isMemberAt("n3", "10.0.0.14:7000", T0.plusMillis(3_000)));

        TraceAnalyzer.TraceAnalysisResult result = analyzer.analyze(new TraceAnalyzer.AnalysisInput(
                List.of(join),
                timeline,
                correlator.correlate(List.of(), List.of()),
                List.of(),
                List.of(n4Role),
                List.of(),
                ENDPOINTS,
                adjustment,
                Optional.of("n1")));

        TraceAnalyzer.CaseAnalysis joinResult = result.caseAnalyses().getFirst();
        assertEquals(3.0, joinResult.joinPropagationSeconds().orElseThrow(), 1e-6);

        TraceEvent roleEvent = joinResult.events().stream()
                .filter(e -> e.eventType() == TraceEvent.EventType.ROLE_QUERY_ACTIVE)
                .findFirst().orElseThrow();
        assertEquals(T0.plusMillis(2_000), roleEvent.instant());
        assertEquals(2.0, roleEvent.secondsSinceCommand(), 1e-6);

        List<TraceEvent> atTwoSeconds = joinResult.events().stream()
                .filter(e -> e.instant().equals(T0.plusMillis(2_000)))
                .toList();
        assertEquals(List.of(TraceEvent.EventType.ROLE_QUERY_ACTIVE, TraceEvent.EventType.READY_OK),
                atTwoSeconds.stream().map(TraceEvent::eventType).toList());
    }

    @Test
    void computesGridMigrationDurationP95AndBaselineP95AndHandlesMissingSamplesAndMultipleRepetitions() {
        TraceCaseInput joinRep1 = TraceCaseInput.singleCommand(
                TraceCaseInput.CaseKind.JOIN, 1, true, "n4-w1", Optional.of("10.0.0.14:7000"),
                T0.plusSeconds(40),
                Optional.empty(),
                Optional.of(T0.plusSeconds(41)),
                Optional.of(T0.plusSeconds(55)));

        TraceCaseInput joinRep2NoSamples = TraceCaseInput.singleCommand(
                TraceCaseInput.CaseKind.JOIN, 2, true, "n4-w1", Optional.of("10.0.0.14:7000"),
                T0.plusSeconds(120),
                Optional.empty(),
                Optional.of(T0.plusSeconds(123)),
                Optional.of(T0.plusSeconds(135)));

        TraceCaseInput uncountedCleanup = TraceCaseInput.singleCommand(
                TraceCaseInput.CaseKind.LEAVE, 1, false, "n4-w1", Optional.of("10.0.0.14:7000"),
                T0.plusSeconds(60),
                Optional.empty(),
                Optional.empty(),
                Optional.of(T0.plusSeconds(70)));

        List<GatewayRoutingEntry> routing = List.of(
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000", "10.0.0.14:7000"), T0.plusSeconds(42), "n1"),
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000"), T0.plusSeconds(65), "n1"),
                new GatewayRoutingEntry("query_ready", List.of("10.0.0.11:7000", "10.0.0.14:7000"), T0.plusSeconds(124), "n1"));

        List<MigrationEvent> migrations = List.of(
                new MigrationEvent("finished", 90, 90, 2_000L, T0.plusSeconds(46), "n1-w1", "n1"),
                new MigrationEvent("finished", 90, 90, 9_000L, T0.plusSeconds(69), "n1-w1", "n1"),
                new MigrationEvent("finished", 90, 90, 4_000L, T0.plusSeconds(128), "n1-w1", "n1"));

        List<LoadObservation> loads = List.of(
                LoadObservation.ok(T0.plusSeconds(5), "/documents/a", 999_000L, "before-baseline", "n1-w1", "n1"),
                LoadObservation.ok(T0.plusSeconds(10), "/documents/a", 10_000L, "base-1", "n1-w1", "n1"),
                LoadObservation.ok(T0.plusSeconds(20), "/documents/a", 20_000L, "base-2", "n1-w1", "n1"),
                LoadObservation.ok(T0.plusSeconds(30), "/documents/a", 30_000L, "base-3", "n1-w1", "n1"),
                LoadObservation.ok(T0.plusSeconds(39), "/documents/a", 40_000L, "base-4", "n1-w1", "n1"),
                LoadObservation.ok(T0.plusSeconds(44), "/documents/a", 50_000L, "mig-1", "n1-w1", "n1"),
                LoadObservation.ok(T0.plusSeconds(45), "/documents/a", 80_000L, "mig-2", "n1-w1", "n1"),
                LoadObservation.ok(T0.plusSeconds(46), "/documents/a", 120_000L, "mig-3", "n1-w1", "n1"),
                LoadObservation.ok(T0.plusSeconds(65), "/documents/a", 500_000L, "cleanup-mig", "n1-w1", "n1")
        );

        TraceAnalyzer.TraceAnalysisResult result = analyzer.analyze(new TraceAnalyzer.AnalysisInput(
                List.of(joinRep1, joinRep2NoSamples, uncountedCleanup),
                RoutingTimeline.of(routing, ClockAdjustment.empty()),
                correlator.correlate(loads, List.of()),
                List.of(),
                List.of(),
                migrations,
                ENDPOINTS,
                ClockAdjustment.empty(),
                Optional.of("n1")));

        assertEquals(3, result.migrations().size());

        TraceAnalyzer.MigrationAnalysis rep1Mig = result.caseAnalyses().get(0).migrations().getFirst();
        assertEquals(2.0, rep1Mig.durationSeconds(), 1e-6);
        assertEquals(3, rep1Mig.migrationSampleCount());
        assertEquals(120.0, rep1Mig.migrationLatencyP95Millis().orElseThrow(), 1e-6);
        assertEquals(4, rep1Mig.baselineSampleCount());
        assertEquals(40.0, rep1Mig.baselineLatencyP95Millis().orElseThrow(), 1e-6);

        TraceAnalyzer.MigrationAnalysis rep2Mig = result.caseAnalyses().get(2).migrations().getFirst();
        assertEquals(4.0, rep2Mig.durationSeconds(), 1e-6);
        assertEquals(0, rep2Mig.migrationSampleCount());
        assertEquals(MetricValue.UnavailableReason.INSUFFICIENT_SAMPLES,
                rep2Mig.migrationLatencyP95Millis().unavailableReason().orElseThrow());
        assertEquals(0, rep2Mig.baselineSampleCount());
        assertEquals(MetricValue.UnavailableReason.INSUFFICIENT_SAMPLES,
                rep2Mig.baselineLatencyP95Millis().unavailableReason().orElseThrow());

        assertEquals(2, result.aggregatedMetrics().joinPropagationSeconds().orElseThrow().count());
        assertEquals(3.0, result.aggregatedMetrics().joinPropagationSeconds().orElseThrow().mean(), 1e-6);
        assertEquals(2, result.aggregatedMetrics().joinReadySeconds().orElseThrow().count());
        assertEquals(2.0, result.aggregatedMetrics().joinReadySeconds().orElseThrow().mean(), 1e-6);

        assertEquals(2, result.aggregatedMetrics().migrationSeconds().orElseThrow().count());
        assertEquals(3.0, result.aggregatedMetrics().migrationSeconds().orElseThrow().mean(), 1e-6);
        assertEquals(1, result.aggregatedMetrics().migrationLatencyP95Millis().orElseThrow().count());
        assertEquals(120.0, result.aggregatedMetrics().migrationLatencyP95Millis().orElseThrow().mean(), 1e-6);
        assertEquals(1, result.aggregatedMetrics().baselineLatencyP95Millis().orElseThrow().count());
        assertEquals(40.0, result.aggregatedMetrics().baselineLatencyP95Millis().orElseThrow().mean(), 1e-6);
    }

    @Test
    void marksRequestMetricsAmbiguousWhenIncompatibleDuplicateIdsFallInCaseWindow() {
        TraceCaseInput leave = TraceCaseInput.singleCommand(
                TraceCaseInput.CaseKind.LEAVE, 1, true, "n3-w1", Optional.of("10.0.0.13:7000"),
                T0,
                Optional.empty(),
                Optional.empty(),
                Optional.of(T0.plusSeconds(10)));

        GatewayRoutingEntry removed = new GatewayRoutingEntry(
                "query_ready", List.of("10.0.0.11:7000"), T0.plusSeconds(3), "n1");

        LoadObservation load = LoadObservation.ok(T0.plusSeconds(1), "/documents/a", 5_000L, "dup-1", "n1-w1", "n1");
        GatewayAccessEntry gw1 = access(T0.plusSeconds(1), "dup-1", 200, "10.0.0.11:7000", "200", "0.005",
                List.of("10.0.0.11:7000"), List.of("200"), List.of("0.005"));
        GatewayAccessEntry gw2 = access(T0.plusSeconds(1), "dup-1", 503, "10.0.0.13:7000", "503", "0.009",
                List.of("10.0.0.13:7000"), List.of("503"), List.of("0.009"));

        TraceAnalyzer.TraceAnalysisResult result = analyzer.analyze(new TraceAnalyzer.AnalysisInput(
                List.of(leave),
                RoutingTimeline.of(List.of(removed), ClockAdjustment.empty()),
                correlator.correlate(List.of(load), List.of(gw1, gw2)),
                List.of(),
                List.of(),
                List.of(),
                ENDPOINTS,
                ClockAdjustment.empty(),
                Optional.of("n1")));

        TraceAnalyzer.CaseAnalysis analysis = result.caseAnalyses().getFirst();
        assertEquals(3.0, analysis.leavePropagationSeconds().orElseThrow(), 1e-6);
        assertEquals(MetricValue.UnavailableReason.AMBIGUOUS_CORRELATION,
                analysis.requestsFailedWhileLeaving().unavailableReason().orElseThrow());
        assertEquals(MetricValue.UnavailableReason.AMBIGUOUS_CORRELATION,
                analysis.requestsRetried().unavailableReason().orElseThrow());
        assertEquals(MetricValue.UnavailableReason.AMBIGUOUS_CORRELATION,
                analysis.requestsFailed().unavailableReason().orElseThrow());
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.reason() == MetricValue.UnavailableReason.AMBIGUOUS_CORRELATION));
    }

    @Test
    void roleMoveWithRoleNotActiveDoesNotCountAsGatewayFailureAndExcludesSaturatedCancelledRows() {
        TraceCaseInput roleMove = TraceCaseInput.roleMove(
                1,
                true,
                "n2-w1",
                Optional.of("10.0.0.12:7000"),
                T0,
                Optional.of(T0.plusSeconds(10)),
                Optional.of(T0.plusSeconds(12)),
                Optional.of(T0.plusSeconds(20)));

        ClockAdjustment clockAdjustment = ClockAdjustment.resolveManifestOffsets(Map.of(
                "n1", new ClockAdjustment.NodeManifestOffsets(
                        Optional.of(Duration.ofMillis(100)),
                        Optional.of(Duration.ofMillis(140))),
                "n2", new ClockAdjustment.NodeManifestOffsets(
                        Optional.of(Duration.ofMillis(-50)),
                        Optional.of(Duration.ofMillis(-20))))).adjustment();

        GatewayRoutingEntry removed = new GatewayRoutingEntry(
                "query_ready", List.of("10.0.0.11:7000"), T0.plusSeconds(3).plusMillis(100), "n1");
        GatewayRoutingEntry added = new GatewayRoutingEntry(
                "query_ready", List.of("10.0.0.11:7000", "10.0.0.12:7000"), T0.plusSeconds(14).plusMillis(100), "n1");

        RoleEvent stopped = new RoleEvent(
                "query",
                RoleEvent.State.ACTIVE,
                RoleEvent.State.STOPPED,
                2L,
                T0.plusSeconds(1).minusMillis(50),
                "n2-w1",
                "n2");
        RoleEvent active = new RoleEvent(
                "query",
                RoleEvent.State.STOPPED,
                RoleEvent.State.ACTIVE,
                3L,
                T0.plusSeconds(11).minusMillis(50),
                "n2-w1",
                "n2");

        HealthObservation criticalRoleNotActive = HealthObservation.of(
                T0.plusSeconds(2), "n2-w1", "10.0.0.12", 7000, HealthObservation.State.CRITICAL);
        HealthObservation passingAgain = HealthObservation.of(
                T0.plusSeconds(13), "n2-w1", "10.0.0.12", 7000, HealthObservation.State.PASSING);

        LoadObservation retriedOk = LoadObservation.ok(
                T0.plusSeconds(2), "/documents/love", 8_000L, "req-retried", "n1-w1", "n1");
        GatewayAccessEntry retriedGateway = access(
                T0.plusSeconds(2).plusMillis(100),
                "req-retried",
                200,
                "10.0.0.12:7000, 10.0.0.11:7000",
                "503, 200",
                "0.002, 0.006",
                List.of("10.0.0.12:7000", "10.0.0.11:7000"),
                List.of("503", "200"),
                List.of("0.002", "0.006"));
        LoadObservation saturated = LoadObservation.saturated(T0.plusSeconds(5), "/documents/love");
        LoadObservation cancelled = LoadObservation.cancelled(T0.plusSeconds(6), "/documents/love", OptionalLong.empty());
        LoadObservation routedAfterRejoin = LoadObservation.ok(
                T0.plusSeconds(15), "/documents/love", 4_000L, "req-after", "n2-w1", "n2");

        TraceAnalyzer.TraceAnalysisResult result = analyzer.analyze(new TraceAnalyzer.AnalysisInput(
                List.of(roleMove),
                RoutingTimeline.of(List.of(removed, added), clockAdjustment),
                correlator.correlate(List.of(retriedOk, saturated, cancelled, routedAfterRejoin), List.of(retriedGateway)),
                List.of(criticalRoleNotActive, passingAgain),
                List.of(stopped, active),
                List.of(),
                ENDPOINTS,
                clockAdjustment,
                Optional.of("n1")));

        TraceAnalyzer.CaseAnalysis analysis = result.caseAnalyses().getFirst();
        assertEquals(3.0, analysis.leavePropagationSeconds().orElseThrow(), 1e-6);
        assertEquals(4.0, analysis.roleRejoinPropagationSeconds().orElseThrow(), 1e-6);
        assertEquals(1L, analysis.requestsRetried().orElseThrow());
        assertEquals(0L, analysis.requestsFailed().orElseThrow());
    }

    private static GatewayAccessEntry access(
            Instant time,
            String requestId,
            int status,
            String rawAddr,
            String rawStatus,
            String rawRespTime,
            List<String> addrs,
            List<String> statuses,
            List<String> respTimes) {
        return new GatewayAccessEntry(
                time, requestId, "GET", "/documents/love", status,
                rawAddr, rawStatus, 0.010, rawRespTime,
                addrs, statuses, respTimes);
    }
}
