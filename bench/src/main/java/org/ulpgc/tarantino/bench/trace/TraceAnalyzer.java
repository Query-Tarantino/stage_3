package org.ulpgc.tarantino.bench.trace;

import org.ulpgc.tarantino.bench.stats.SummaryStats;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * In-memory deterministic analyzer for the four routing-trace cases and grid migrations of SPEC §12.4.
 *
 * <p>Clock contract (no double adjustment):
 * {@link TraceCaseInput}, {@link LoadObservation}, {@link HealthObservation} and {@link RoutingTimeline} instants are
 * already on the operator machine's clock. {@link RoleEvent}, {@link MigrationEvent} and unmatched
 * {@link GatewayAccessEntry} instants are on their respective node clocks and are converted once via
 * {@link ClockAdjustment#toOperatorTime(String, Instant)}.</p>
 *
 * <p>The events of a case are searched from its command until just before the next case's command, not only until its
 * {@code window_end_at}: the gateways' {@code routing} lines and the first routed request may come after the script has
 * closed the case.</p>
 *
 * <p>Missing events, unresolvable worker endpoints, empty latency windows and ambiguous duplicate correlations are
 * surfaced explicitly through {@link MetricValue} and {@link Diagnostic} rather than converted to zero.</p>
 */
public final class TraceAnalyzer {

    private static final String QUERY_ROLE = "query";
    private static final long BASELINE_SECONDS = 30L;
    private static final double NANOS_PER_SECOND = 1_000_000_000.0;
    private static final double MILLIS_PER_SECOND = 1_000.0;
    private static final double P95 = 0.95;

    private static final Comparator<TraceCaseInput> CASE_ORDER = Comparator
            .comparing(TraceCaseInput::commandAt)
            .thenComparingInt(TraceCaseInput::repetition)
            .thenComparing(TraceCaseInput::kind)
            .thenComparing(TraceCaseInput::instance);

    /** Input bundle passed to {@link #analyze(AnalysisInput)}. */
    public record AnalysisInput(
            List<TraceCaseInput> cases,
            RoutingTimeline routingTimeline,
            RequestCorrelator.CorrelationResult correlation,
            List<HealthObservation> healthObservations,
            List<RoleEvent> roleEvents,
            List<MigrationEvent> migrationEvents,
            Map<String, String> workerEndpoints,
            ClockAdjustment clockAdjustment,
            Optional<String> gatewayNode) {

        public AnalysisInput {
            cases = List.copyOf(Objects.requireNonNull(cases, "cases must not be null"));
            Objects.requireNonNull(routingTimeline, "routingTimeline must not be null");
            Objects.requireNonNull(correlation, "correlation must not be null");
            healthObservations = List.copyOf(Objects.requireNonNull(healthObservations, "healthObservations must not be null"));
            roleEvents = List.copyOf(Objects.requireNonNull(roleEvents, "roleEvents must not be null"));
            migrationEvents = List.copyOf(Objects.requireNonNull(migrationEvents, "migrationEvents must not be null"));
            workerEndpoints = Map.copyOf(Objects.requireNonNull(workerEndpoints, "workerEndpoints must not be null"));
            Objects.requireNonNull(clockAdjustment, "clockAdjustment must not be null");
            Objects.requireNonNull(gatewayNode, "gatewayNode must not be null");
        }
    }

    /** Diagnostic note recorded whenever a metric or instance cannot be cleanly resolved. */
    public record Diagnostic(
            TraceCaseInput.CaseKind caseKind,
            int repetition,
            String instance,
            MetricValue.UnavailableReason reason,
            String message) {
    }

    /** Per-migration rebalancing measurement in design {@code grid} (SPEC §9 and §12.4). */
    public record MigrationAnalysis(
            TraceCaseInput.CaseKind caseKind,
            int repetition,
            boolean counted,
            String instance,
            MigrationEvent migration,
            Instant operatorStartedAt,
            Instant operatorFinishedAt,
            double durationSeconds,
            int migrationSampleCount,
            MetricValue<Double> migrationLatencyP95Millis,
            int baselineSampleCount,
            MetricValue<Double> baselineLatencyP95Millis) {
    }

    /** Per-case reconstructed events and metrics (SPEC §12.4). */
    public record CaseAnalysis(
            TraceCaseInput input,
            Optional<String> resolvedEndpoint,
            Instant lastEventAt,
            List<TraceEvent> events,
            MetricValue<Double> joinPropagationSeconds,
            MetricValue<Double> joinReadySeconds,
            MetricValue<Double> leavePropagationSeconds,
            MetricValue<Double> recoverPropagationSeconds,
            MetricValue<Double> roleRejoinPropagationSeconds,
            MetricValue<Long> requestsFailedWhileLeaving,
            MetricValue<Long> requestsRetried,
            MetricValue<Long> requestsFailed,
            List<MigrationAnalysis> migrations) {
    }

    /** Aggregated figures over {@code counted == true} cases and migrations only, using {@link SummaryStats}. */
    public record AggregatedMetrics(
            MetricValue<SummaryStats.Metrics> joinPropagationSeconds,
            MetricValue<SummaryStats.Metrics> joinReadySeconds,
            MetricValue<SummaryStats.Metrics> leavePropagationSeconds,
            MetricValue<SummaryStats.Metrics> recoverPropagationSeconds,
            MetricValue<SummaryStats.Metrics> requestsFailedWhileLeaving,
            Map<TraceCaseInput.CaseKind, MetricValue<SummaryStats.Metrics>> requestsRetriedByCase,
            Map<TraceCaseInput.CaseKind, MetricValue<SummaryStats.Metrics>> requestsFailedByCase,
            MetricValue<SummaryStats.Metrics> migrationSeconds,
            MetricValue<SummaryStats.Metrics> migrationLatencyP95Millis,
            MetricValue<SummaryStats.Metrics> baselineLatencyP95Millis) {
    }

    /** Complete immutable output of {@link TraceAnalyzer#analyze(AnalysisInput)}. */
    public record TraceAnalysisResult(
            List<CaseAnalysis> caseAnalyses,
            List<TraceEvent> events,
            List<MigrationAnalysis> migrations,
            AggregatedMetrics aggregatedMetrics,
            List<Diagnostic> diagnostics) {
    }

    private record AdjustedRoleEvent(RoleEvent original, Instant operatorAt) {
    }

    private record AdjustedMigrationEvent(MigrationEvent original, Instant operatorStart, Instant operatorEnd) {
    }

    private record AdjustedUnmatchedGateway(GatewayAccessEntry entry, Instant operatorTime) {
    }

    /** Analyzes all provided routing-trace cases deterministically in memory. */
    public TraceAnalysisResult analyze(AnalysisInput input) {
        Objects.requireNonNull(input, "input must not be null");

        List<TraceCaseInput> orderedCases = input.cases().stream().sorted(CASE_ORDER).toList();
        List<HealthObservation> orderedHealth = input.healthObservations().stream()
                .sorted(Comparator.comparing(HealthObservation::instant)
                        .thenComparing(obs -> obs.workerId().orElse(""))
                        .thenComparing(obs -> obs.endpoint().orElse("")))
                .toList();
        List<AdjustedRoleEvent> orderedRoles = input.roleEvents().stream()
                .map(event -> new AdjustedRoleEvent(event, input.clockAdjustment().toOperatorTime(event.node(), event.at())))
                .sorted(Comparator.comparing(AdjustedRoleEvent::operatorAt)
                        .thenComparing(item -> item.original().worker())
                        .thenComparing(item -> item.original().role())
                        .thenComparing(item -> item.original().to()))
                .toList();
        List<AdjustedMigrationEvent> orderedMigrations = input.migrationEvents().stream()
                .map(event -> new AdjustedMigrationEvent(
                        event,
                        input.clockAdjustment().toOperatorTime(event.node(), event.startedAt()),
                        input.clockAdjustment().toOperatorTime(event.node(), event.finishedAt())))
                .sorted(Comparator.comparing(AdjustedMigrationEvent::operatorEnd)
                        .thenComparing(AdjustedMigrationEvent::operatorStart)
                        .thenComparing(item -> item.original().worker()))
                .toList();
        List<AdjustedUnmatchedGateway> unmatchedGateways = input.correlation().unmatchedGatewayEntries().stream()
                .map(entry -> new AdjustedUnmatchedGateway(
                        entry,
                        input.gatewayNode()
                                .map(node -> input.clockAdjustment().toOperatorTime(node, entry.time()))
                                .orElse(entry.time())))
                .toList();

        List<LoadObservation> allClientObservations = input.correlation().allClientObservations();
        List<CaseAnalysis> caseAnalyses = new ArrayList<>(orderedCases.size());
        List<TraceEvent> allEvents = new ArrayList<>();
        List<MigrationAnalysis> allMigrations = new ArrayList<>();
        List<Diagnostic> diagnostics = new ArrayList<>();

        for (int i = 0; i < orderedCases.size(); i++) {
            TraceCaseInput traceCase = orderedCases.get(i);
            Instant searchEnd = resolveSearchEnd(orderedCases, i);
            CaseAnalysis analysis = analyzeCase(
                    traceCase,
                    searchEnd,
                    input,
                    orderedHealth,
                    orderedRoles,
                    orderedMigrations,
                    allClientObservations,
                    unmatchedGateways,
                    diagnostics);
            caseAnalyses.add(analysis);
            allEvents.addAll(analysis.events());
            allMigrations.addAll(analysis.migrations());
        }

        allEvents.sort(TraceEvent.ORDER);
        AggregatedMetrics aggregated = aggregate(caseAnalyses, allMigrations);

        return new TraceAnalysisResult(
                List.copyOf(caseAnalyses),
                List.copyOf(allEvents),
                List.copyOf(allMigrations),
                aggregated,
                List.copyOf(diagnostics));
    }

    private CaseAnalysis analyzeCase(
            TraceCaseInput traceCase,
            Instant searchEnd,
            AnalysisInput input,
            List<HealthObservation> orderedHealth,
            List<AdjustedRoleEvent> orderedRoles,
            List<AdjustedMigrationEvent> orderedMigrations,
            List<LoadObservation> allClientObservations,
            List<AdjustedUnmatchedGateway> unmatchedGateways,
            List<Diagnostic> diagnostics) {
        Optional<String> endpoint = resolveEndpoint(traceCase, input.workerEndpoints());
        if (endpoint.isEmpty()) {
            diagnostics.add(new Diagnostic(
                    traceCase.kind(),
                    traceCase.repetition(),
                    traceCase.instance(),
                    MetricValue.UnavailableReason.UNRESOLVABLE_INSTANCE,
                    "No explicit host:port endpoint mapping available for worker " + traceCase.instance()));
        }

        List<TraceEvent> events = new ArrayList<>();
        events.add(TraceEvent.of(traceCase, TraceEvent.EventType.COMMAND, traceCase.commandAt()));

        MetricValue<Double> joinPropagation = MetricValue.unavailable(MetricValue.UnavailableReason.INSUFFICIENT_DATA);
        MetricValue<Double> joinReady = MetricValue.unavailable(MetricValue.UnavailableReason.INSUFFICIENT_DATA);
        MetricValue<Double> leavePropagation = MetricValue.unavailable(MetricValue.UnavailableReason.INSUFFICIENT_DATA);
        MetricValue<Double> recoverPropagation = MetricValue.unavailable(MetricValue.UnavailableReason.INSUFFICIENT_DATA);
        MetricValue<Double> roleRejoinPropagation = MetricValue.unavailable(MetricValue.UnavailableReason.INSUFFICIENT_DATA);
        MetricValue<Long> requestsFailedWhileLeaving = MetricValue.unavailable(MetricValue.UnavailableReason.INSUFFICIENT_DATA);

        switch (traceCase.kind()) {
            case JOIN -> {
                Optional<Instant> routingAdded = collectJoinOrRecoverEvents(
                        traceCase, searchEnd, endpoint, input, orderedHealth, orderedRoles, allClientObservations, events);
                joinPropagation = propagationMetric(traceCase.commandAt(), endpoint, routingAdded);
                joinReady = traceCase.readyOkAt()
                        .map(readyAt -> MetricValue.calculated(secondsBetween(traceCase.commandAt(), readyAt)))
                        .orElseGet(() -> MetricValue.unavailable(MetricValue.UnavailableReason.MISSING_EVENT));
            }
            case RECOVER -> {
                Optional<Instant> routingAdded = collectJoinOrRecoverEvents(
                        traceCase, searchEnd, endpoint, input, orderedHealth, orderedRoles, allClientObservations, events);
                recoverPropagation = propagationMetric(traceCase.commandAt(), endpoint, routingAdded);
                joinReady = traceCase.readyOkAt()
                        .map(readyAt -> MetricValue.calculated(secondsBetween(traceCase.commandAt(), readyAt)))
                        .orElseGet(() -> MetricValue.unavailable(MetricValue.UnavailableReason.MISSING_EVENT));
            }
            case LEAVE -> {
                Optional<Instant> routingRemoved = endpoint.flatMap(ep -> input.routingTimeline()
                        .firstWithout(ep, traceCase.commandAt(), searchEnd)
                        .map(RoutingTimeline.NormalizedEntry::operatorInstant));
                routingRemoved.ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.ROUTING_REMOVED, at)));

                findFirstHealth(orderedHealth, traceCase.instance(), endpoint, HealthObservation.State.CRITICAL,
                        traceCase.commandAt(), searchEnd)
                        .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.CONSUL_CRITICAL, at)));

                Instant affectedEnd = routingRemoved.orElse(searchEnd);
                findFirstAffectedRequest(input.correlation(), allClientObservations, endpoint,
                        traceCase.commandAt(), affectedEnd)
                        .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.FIRST_AFFECTED_REQUEST, at)));

                leavePropagation = propagationMetric(traceCase.commandAt(), endpoint, routingRemoved);
                if (endpoint.isEmpty()) {
                    requestsFailedWhileLeaving = MetricValue.unavailable(MetricValue.UnavailableReason.UNRESOLVABLE_INSTANCE);
                } else if (routingRemoved.isEmpty()) {
                    requestsFailedWhileLeaving = MetricValue.unavailable(MetricValue.UnavailableReason.MISSING_EVENT);
                } else if (hasAmbiguousCorrelationInWindow(input.correlation(), traceCase.commandAt(), routingRemoved.get(),
                        input.gatewayNode(), input.clockAdjustment())) {
                    requestsFailedWhileLeaving = MetricValue.unavailable(MetricValue.UnavailableReason.AMBIGUOUS_CORRELATION);
                } else {
                    requestsFailedWhileLeaving = MetricValue.calculated(
                            countFailedClientRequests(allClientObservations, traceCase.commandAt(), routingRemoved.get()));
                }
            }
            case ROLE_MOVE -> {
                Instant leaveUpper = traceCase.rejoinCommandAt().orElse(searchEnd);
                findFirstRoleState(orderedRoles, traceCase.instance(),
                        List.of(RoleEvent.State.STOPPING, RoleEvent.State.STOPPED), traceCase.commandAt(), leaveUpper)
                        .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.ROLE_QUERY_STOPPED, at)));
                findFirstHealth(orderedHealth, traceCase.instance(), endpoint, HealthObservation.State.CRITICAL,
                        traceCase.commandAt(), leaveUpper)
                        .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.CONSUL_CRITICAL, at)));

                Optional<Instant> routingRemoved = endpoint.flatMap(ep -> input.routingTimeline()
                        .firstWithout(ep, traceCase.commandAt(), leaveUpper)
                        .map(RoutingTimeline.NormalizedEntry::operatorInstant));
                routingRemoved.ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.ROUTING_REMOVED, at)));
                leavePropagation = propagationMetric(traceCase.commandAt(), endpoint, routingRemoved);

                Optional<Instant> rejoinSearchStart = Optional.empty();
                if (traceCase.rejoinCommandAt().isPresent()) {
                    Instant rejoinCmd = traceCase.rejoinCommandAt().get();
                    events.add(TraceEvent.of(traceCase, TraceEvent.EventType.REJOIN_COMMAND, rejoinCmd));
                    rejoinSearchStart = Optional.of(rejoinCmd);
                } else if (routingRemoved.isPresent()) {
                    rejoinSearchStart = Optional.of(routingRemoved.get().plusNanos(1L));
                }

                if (rejoinSearchStart.isPresent()) {
                    Instant rejoinStart = rejoinSearchStart.get();
                    findFirstRoleState(orderedRoles, traceCase.instance(), List.of(RoleEvent.State.ACTIVE),
                            rejoinStart, searchEnd)
                            .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.ROLE_QUERY_ACTIVE, at)));
                    traceCase.readyOkAt()
                            .filter(at -> !at.isBefore(rejoinStart) && !at.isAfter(searchEnd))
                            .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.READY_OK, at)));
                    findFirstHealth(orderedHealth, traceCase.instance(), endpoint, HealthObservation.State.PASSING,
                            rejoinStart, searchEnd)
                            .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.CONSUL_PASSING, at)));
                    Optional<Instant> routingAdded = endpoint.flatMap(ep -> input.routingTimeline()
                            .firstContaining(ep, rejoinStart, searchEnd)
                            .map(RoutingTimeline.NormalizedEntry::operatorInstant));
                    routingAdded.ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.ROUTING_ADDED, at)));
                    findFirstRoutedRequest(input.correlation(), allClientObservations, traceCase.instance(), endpoint,
                            rejoinStart, searchEnd)
                            .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.FIRST_ROUTED_REQUEST, at)));

                    if (traceCase.rejoinCommandAt().isPresent()) {
                        roleRejoinPropagation = propagationMetric(traceCase.rejoinCommandAt().get(), endpoint, routingAdded);
                    } else {
                        roleRejoinPropagation = MetricValue.unavailable(MetricValue.UnavailableReason.MISSING_EVENT);
                    }
                } else {
                    roleRejoinPropagation = endpoint.isEmpty()
                            ? MetricValue.unavailable(MetricValue.UnavailableReason.UNRESOLVABLE_INSTANCE)
                            : MetricValue.unavailable(MetricValue.UnavailableReason.MISSING_EVENT);
                }
            }
        }

        List<MigrationAnalysis> caseMigrations = analyzeCaseMigrations(
                traceCase, searchEnd, orderedMigrations, allClientObservations, events);

        events.sort(TraceEvent.ORDER);
        Instant lastEventAt = events.stream()
                .map(TraceEvent::instant)
                .max(Comparator.naturalOrder())
                .orElse(traceCase.commandAt());

        boolean ambiguous = hasAmbiguousCorrelationInWindow(
                input.correlation(), traceCase.commandAt(), lastEventAt, input.gatewayNode(), input.clockAdjustment());
        MetricValue<Long> requestsRetried;
        MetricValue<Long> requestsFailed;
        if (ambiguous) {
            diagnostics.add(new Diagnostic(
                    traceCase.kind(),
                    traceCase.repetition(),
                    traceCase.instance(),
                    MetricValue.UnavailableReason.AMBIGUOUS_CORRELATION,
                    "Incompatible duplicate request_id entries fall inside case window"));
            requestsRetried = MetricValue.unavailable(MetricValue.UnavailableReason.AMBIGUOUS_CORRELATION);
            requestsFailed = MetricValue.unavailable(MetricValue.UnavailableReason.AMBIGUOUS_CORRELATION);
        } else {
            requestsRetried = MetricValue.calculated(
                    countRetriedRequests(input.correlation(), unmatchedGateways, traceCase.commandAt(), lastEventAt));
            requestsFailed = MetricValue.calculated(
                    countFailedClientRequests(allClientObservations, traceCase.commandAt(), lastEventAt));
        }

        return new CaseAnalysis(
                traceCase,
                endpoint,
                lastEventAt,
                List.copyOf(events),
                joinPropagation,
                joinReady,
                leavePropagation,
                recoverPropagation,
                roleRejoinPropagation,
                requestsFailedWhileLeaving,
                requestsRetried,
                requestsFailed,
                List.copyOf(caseMigrations));
    }

    private Optional<Instant> collectJoinOrRecoverEvents(
            TraceCaseInput traceCase,
            Instant searchEnd,
            Optional<String> endpoint,
            AnalysisInput input,
            List<HealthObservation> orderedHealth,
            List<AdjustedRoleEvent> orderedRoles,
            List<LoadObservation> allClientObservations,
            List<TraceEvent> events) {
        traceCase.healthOkAt()
                .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.HEALTH_OK, at)));
        findFirstRoleState(orderedRoles, traceCase.instance(), List.of(RoleEvent.State.ACTIVE),
                traceCase.commandAt(), searchEnd)
                .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.ROLE_QUERY_ACTIVE, at)));
        traceCase.readyOkAt()
                .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.READY_OK, at)));
        findFirstHealth(orderedHealth, traceCase.instance(), endpoint, HealthObservation.State.PASSING,
                traceCase.commandAt(), searchEnd)
                .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.CONSUL_PASSING, at)));

        Optional<Instant> routingAdded = endpoint.flatMap(ep -> input.routingTimeline()
                .firstContaining(ep, traceCase.commandAt(), searchEnd)
                .map(RoutingTimeline.NormalizedEntry::operatorInstant));
        routingAdded.ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.ROUTING_ADDED, at)));

        findFirstRoutedRequest(input.correlation(), allClientObservations, traceCase.instance(), endpoint,
                traceCase.commandAt(), searchEnd)
                .ifPresent(at -> events.add(TraceEvent.of(traceCase, TraceEvent.EventType.FIRST_ROUTED_REQUEST, at)));
        return routingAdded;
    }

    private List<MigrationAnalysis> analyzeCaseMigrations(
            TraceCaseInput traceCase,
            Instant searchEnd,
            List<AdjustedMigrationEvent> orderedMigrations,
            List<LoadObservation> allClientObservations,
            List<TraceEvent> events) {
        List<MigrationAnalysis> results = new ArrayList<>();
        Instant baselineStart = traceCase.commandAt().minusSeconds(BASELINE_SECONDS);
        Instant baselineEndExclusive = traceCase.commandAt();
        List<Double> baselineMillis = successLatenciesMillis(allClientObservations, baselineStart, baselineEndExclusive, false);
        MetricValue<Double> baselineP95 = baselineMillis.isEmpty()
                ? MetricValue.unavailable(MetricValue.UnavailableReason.INSUFFICIENT_SAMPLES)
                : MetricValue.calculated(nearestRankPercentile(baselineMillis, P95));

        for (AdjustedMigrationEvent item : orderedMigrations) {
            if (item.operatorEnd().isBefore(traceCase.commandAt()) || item.operatorEnd().isAfter(searchEnd)) {
                continue;
            }
            events.add(TraceEvent.of(traceCase, TraceEvent.EventType.MIGRATION_FINISHED, item.operatorEnd()));
            List<Double> migrationMillis = successLatenciesMillis(
                    allClientObservations, item.operatorStart(), item.operatorEnd(), true);
            MetricValue<Double> migrationP95 = migrationMillis.isEmpty()
                    ? MetricValue.unavailable(MetricValue.UnavailableReason.INSUFFICIENT_SAMPLES)
                    : MetricValue.calculated(nearestRankPercentile(migrationMillis, P95));
            results.add(new MigrationAnalysis(
                    traceCase.kind(),
                    traceCase.repetition(),
                    traceCase.counted(),
                    traceCase.instance(),
                    item.original(),
                    item.operatorStart(),
                    item.operatorEnd(),
                    item.original().tookMillis() / MILLIS_PER_SECOND,
                    migrationMillis.size(),
                    migrationP95,
                    baselineMillis.size(),
                    baselineP95));
        }
        return results;
    }

    private AggregatedMetrics aggregate(
            List<CaseAnalysis> caseAnalyses,
            List<MigrationAnalysis> migrations) {
        List<Double> joinProp = new ArrayList<>();
        List<Double> joinReady = new ArrayList<>();
        List<Double> leaveProp = new ArrayList<>();
        List<Double> recoverProp = new ArrayList<>();
        List<Double> failedWhileLeaving = new ArrayList<>();
        Map<TraceCaseInput.CaseKind, List<Double>> retriedByCase = new EnumMap<>(TraceCaseInput.CaseKind.class);
        Map<TraceCaseInput.CaseKind, List<Double>> failedByCase = new EnumMap<>(TraceCaseInput.CaseKind.class);

        for (CaseAnalysis analysis : caseAnalyses) {
            if (!analysis.input().counted()) {
                continue;
            }
            TraceCaseInput.CaseKind kind = analysis.input().kind();
            if (kind == TraceCaseInput.CaseKind.JOIN) {
                analysis.joinPropagationSeconds().value().ifPresent(joinProp::add);
                analysis.joinReadySeconds().value().ifPresent(joinReady::add);
            } else if (kind == TraceCaseInput.CaseKind.LEAVE) {
                analysis.leavePropagationSeconds().value().ifPresent(leaveProp::add);
                analysis.requestsFailedWhileLeaving().value().ifPresent(v -> failedWhileLeaving.add(v.doubleValue()));
            } else if (kind == TraceCaseInput.CaseKind.RECOVER) {
                analysis.recoverPropagationSeconds().value().ifPresent(recoverProp::add);
            }
            analysis.requestsRetried().value().ifPresent(
                    v -> retriedByCase.computeIfAbsent(kind, k -> new ArrayList<>()).add(v.doubleValue()));
            analysis.requestsFailed().value().ifPresent(
                    v -> failedByCase.computeIfAbsent(kind, k -> new ArrayList<>()).add(v.doubleValue()));
        }

        List<Double> migrationSeconds = new ArrayList<>();
        List<Double> migrationP95 = new ArrayList<>();
        List<Double> baselineP95 = new ArrayList<>();
        for (MigrationAnalysis migration : migrations) {
            if (!migration.counted()) {
                continue;
            }
            migrationSeconds.add(migration.durationSeconds());
            migration.migrationLatencyP95Millis().value().ifPresent(migrationP95::add);
            migration.baselineLatencyP95Millis().value().ifPresent(baselineP95::add);
        }

        Map<TraceCaseInput.CaseKind, MetricValue<SummaryStats.Metrics>> summarizedRetried = new EnumMap<>(TraceCaseInput.CaseKind.class);
        Map<TraceCaseInput.CaseKind, MetricValue<SummaryStats.Metrics>> summarizedFailed = new EnumMap<>(TraceCaseInput.CaseKind.class);
        for (TraceCaseInput.CaseKind kind : TraceCaseInput.CaseKind.values()) {
            summarizedRetried.put(kind, summarize(retriedByCase.getOrDefault(kind, List.of())));
            summarizedFailed.put(kind, summarize(failedByCase.getOrDefault(kind, List.of())));
        }

        return new AggregatedMetrics(
                summarize(joinProp),
                summarize(joinReady),
                summarize(leaveProp),
                summarize(recoverProp),
                summarize(failedWhileLeaving),
                Collections.unmodifiableMap(summarizedRetried),
                Collections.unmodifiableMap(summarizedFailed),
                summarize(migrationSeconds),
                summarize(migrationP95),
                summarize(baselineP95));
    }

    private static MetricValue<SummaryStats.Metrics> summarize(List<Double> values) {
        if (values.isEmpty()) {
            return MetricValue.unavailable(MetricValue.UnavailableReason.INSUFFICIENT_DATA);
        }
        return MetricValue.calculated(SummaryStats.calculate(values));
    }

    private static MetricValue<Double> propagationMetric(
            Instant commandAt,
            Optional<String> endpoint,
            Optional<Instant> routingAt) {
        if (endpoint.isEmpty()) {
            return MetricValue.unavailable(MetricValue.UnavailableReason.UNRESOLVABLE_INSTANCE);
        }
        if (routingAt.isEmpty()) {
            return MetricValue.unavailable(MetricValue.UnavailableReason.MISSING_EVENT);
        }
        return MetricValue.calculated(secondsBetween(commandAt, routingAt.get()));
    }

    private static Optional<String> resolveEndpoint(TraceCaseInput traceCase, Map<String, String> workerEndpoints) {
        if (traceCase.endpoint().isPresent()) {
            return traceCase.endpoint();
        }
        return RoutingTimeline.resolveEndpoint(traceCase.instance(), workerEndpoints);
    }

    private static Instant resolveSearchEnd(List<TraceCaseInput> orderedCases, int index) {
        TraceCaseInput current = orderedCases.get(index);
        for (int next = index + 1; next < orderedCases.size(); next++) {
            Instant nextCommand = orderedCases.get(next).commandAt();
            if (nextCommand.isAfter(current.commandAt())) {
                return nextCommand.minusNanos(1L);
            }
        }
        return Instant.MAX;
    }

    private static Optional<Instant> findFirstHealth(
            List<HealthObservation> orderedHealth,
            String instance,
            Optional<String> endpoint,
            HealthObservation.State state,
            Instant fromInclusive,
            Instant toInclusive) {
        for (HealthObservation obs : orderedHealth) {
            if (obs.instant().isBefore(fromInclusive)) {
                continue;
            }
            if (obs.instant().isAfter(toInclusive)) {
                break;
            }
            if (obs.state() == state && obs.matches(instance, endpoint)) {
                return Optional.of(obs.instant());
            }
        }
        return Optional.empty();
    }

    private static Optional<Instant> findFirstRoleState(
            List<AdjustedRoleEvent> orderedRoles,
            String instance,
            List<RoleEvent.State> targetStates,
            Instant fromInclusive,
            Instant toInclusive) {
        for (AdjustedRoleEvent item : orderedRoles) {
            if (item.operatorAt().isBefore(fromInclusive)) {
                continue;
            }
            if (item.operatorAt().isAfter(toInclusive)) {
                break;
            }
            RoleEvent event = item.original();
            if (QUERY_ROLE.equals(event.role())
                    && instance.equals(event.worker())
                    && targetStates.contains(event.to())) {
                return Optional.of(item.operatorAt());
            }
        }
        return Optional.empty();
    }

    private static Optional<Instant> findFirstRoutedRequest(
            RequestCorrelator.CorrelationResult correlation,
            List<LoadObservation> allClientObservations,
            String instance,
            Optional<String> endpoint,
            Instant fromInclusive,
            Instant toInclusive) {
        Instant earliest = null;
        for (RequestCorrelator.CorrelatedRequest item : correlation.correlatedRequests()) {
            Instant at = item.load().instant();
            if (at.isBefore(fromInclusive) || at.isAfter(toInclusive)) {
                continue;
            }
            if (!item.load().isSuccess()) {
                continue;
            }
            boolean matchesWorker = item.load().worker().map(instance::equals).orElse(false);
            boolean matchesEndpoint = endpoint.isPresent() && item.finalUpstreamAddr().equals(endpoint);
            if (matchesWorker || matchesEndpoint) {
                if (earliest == null || at.isBefore(earliest)) {
                    earliest = at;
                }
            }
        }
        for (LoadObservation obs : allClientObservations) {
            Instant at = obs.instant();
            if (at.isBefore(fromInclusive) || at.isAfter(toInclusive)) {
                continue;
            }
            if (obs.isSuccess() && obs.worker().map(instance::equals).orElse(false)) {
                if (earliest == null || at.isBefore(earliest)) {
                    earliest = at;
                }
            }
        }
        return Optional.ofNullable(earliest);
    }

    private static Optional<Instant> findFirstAffectedRequest(
            RequestCorrelator.CorrelationResult correlation,
            List<LoadObservation> allClientObservations,
            Optional<String> leavingEndpoint,
            Instant fromInclusive,
            Instant toInclusive) {
        Instant earliest = null;
        for (RequestCorrelator.CorrelatedRequest item : correlation.correlatedRequests()) {
            Instant at = item.load().instant();
            if (at.isBefore(fromInclusive) || at.isAfter(toInclusive)) {
                continue;
            }
            boolean hitLeaving = leavingEndpoint.isPresent()
                    && item.gateway().upstreamAddrs().contains(leavingEndpoint.get());
            if ((item.isGatewayRetried() && (leavingEndpoint.isEmpty() || hitLeaving)) || item.load().isFailed()) {
                if (earliest == null || at.isBefore(earliest)) {
                    earliest = at;
                }
            }
        }
        for (LoadObservation obs : allClientObservations) {
            Instant at = obs.instant();
            if (at.isBefore(fromInclusive) || at.isAfter(toInclusive)) {
                continue;
            }
            if (obs.isFailed()) {
                if (earliest == null || at.isBefore(earliest)) {
                    earliest = at;
                }
            }
        }
        return Optional.ofNullable(earliest);
    }

    private static long countFailedClientRequests(
            List<LoadObservation> allClientObservations,
            Instant fromInclusive,
            Instant toInclusive) {
        long count = 0L;
        for (LoadObservation obs : allClientObservations) {
            Instant at = obs.instant();
            if (!at.isBefore(fromInclusive) && !at.isAfter(toInclusive) && obs.isFailed()) {
                count++;
            }
        }
        return count;
    }

    private static long countRetriedRequests(
            RequestCorrelator.CorrelationResult correlation,
            List<AdjustedUnmatchedGateway> unmatchedGateways,
            Instant fromInclusive,
            Instant toInclusive) {
        long count = 0L;
        for (RequestCorrelator.CorrelatedRequest item : correlation.correlatedRequests()) {
            Instant at = item.load().instant();
            if (!at.isBefore(fromInclusive) && !at.isAfter(toInclusive) && item.isGatewayRetried()) {
                count++;
            }
        }
        for (AdjustedUnmatchedGateway item : unmatchedGateways) {
            Instant at = item.operatorTime();
            if (!at.isBefore(fromInclusive) && !at.isAfter(toInclusive)
                    && RequestCorrelator.retryStatusOf(item.entry()) == RequestCorrelator.RetryStatus.RETRIED) {
                count++;
            }
        }
        return count;
    }

    private static boolean hasAmbiguousCorrelationInWindow(
            RequestCorrelator.CorrelationResult correlation,
            Instant fromInclusive,
            Instant toInclusive,
            Optional<String> gatewayNode,
            ClockAdjustment clockAdjustment) {
        for (RequestCorrelator.DuplicateRecord record : correlation.ambiguousRecords()) {
            for (LoadObservation load : record.loadEntries()) {
                if (!load.instant().isBefore(fromInclusive) && !load.instant().isAfter(toInclusive)) {
                    return true;
                }
            }
            for (GatewayAccessEntry entry : record.gatewayEntries()) {
                Instant at = gatewayNode
                        .map(node -> clockAdjustment.toOperatorTime(node, entry.time()))
                        .orElse(entry.time());
                if (!at.isBefore(fromInclusive) && !at.isAfter(toInclusive)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<Double> successLatenciesMillis(
            List<LoadObservation> observations,
            Instant fromInclusive,
            Instant toBound,
            boolean endInclusive) {
        List<Double> values = new ArrayList<>();
        for (LoadObservation obs : observations) {
            if (!obs.isSuccess() || obs.latencyMicros().isEmpty()) {
                continue;
            }
            Instant at = obs.instant();
            if (at.isBefore(fromInclusive)) {
                continue;
            }
            boolean withinEnd = endInclusive ? !at.isAfter(toBound) : at.isBefore(toBound);
            if (withinEnd) {
                values.add(obs.latencyMillis().orElseThrow());
            }
        }
        values.sort(Double::compareTo);
        return values;
    }

    static double nearestRankPercentile(List<Double> sortedValues, double fraction) {
        int index = (int) Math.ceil(fraction * sortedValues.size()) - 1;
        return sortedValues.get(Math.max(0, Math.min(index, sortedValues.size() - 1)));
    }

    private static double secondsBetween(Instant start, Instant end) {
        return Duration.between(start, end).toNanos() / NANOS_PER_SECOND;
    }
}
