package org.ulpgc.tarantino.bench.trace;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.stats.SummaryStats;
import org.ulpgc.tarantino.bench.trace.TraceAnalyzer.MigrationAnalysis;
import org.ulpgc.tarantino.bench.trace.TraceAnalyzer.TraceAnalysisResult;
import org.ulpgc.tarantino.bench.trace.TraceCaseInput.CaseKind;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What {@code bench trace} writes into a run (SPEC §12.4 and §9): {@code trace.csv}, one row per event of every case;
 * {@code routing.csv}, the members of {@code query_ready} after each render of each gateway; and the routing-trace
 * measures added to {@code summary.csv}, under the run's design and, for the ones of each case, its case. A measure
 * with no value is left out and logged.
 */
final class TraceReport {

    static final String TRACE_FILE = "trace.csv";
    static final String ROUTING_FILE = "routing.csv";
    static final String TRACE_HEADER = "case,repetition,instance,event,instant,seconds_since_command";
    static final String ROUTING_HEADER = "instant,gateway,members";

    private static final Logger LOGGER = LoggerFactory.getLogger(TraceReport.class);
    private static final String MEMBER_SEPARATOR = ";";
    private static final String FIELD_SEPARATOR = ",";
    private static final String SECONDS = "s";
    private static final String REQUESTS = "requests";
    private static final String MILLISECONDS = "ms";
    private static final String SECONDS_FORMAT = "%.3f";
    private static final String DURING_MIGRATION = "migration";
    private static final String BEFORE_COMMAND = "before";

    private final Path runDirectory;
    private final String design;

    TraceReport(Path runDirectory, String design) {
        this.runDirectory = runDirectory;
        this.design = design;
    }

    void write(TraceAnalysisResult result, RoutingTimeline routing) throws IOException {
        Files.write(runDirectory.resolve(TRACE_FILE), Stream.concat(Stream.of(TRACE_HEADER),
                result.events().stream().map(TraceReport::traceRow)).toList());
        Files.write(runDirectory.resolve(ROUTING_FILE), Stream.concat(Stream.of(ROUTING_HEADER),
                routing.queryReadyEntries().stream().map(TraceReport::routingRow)).toList());
        addToSummary(result);
    }

    private void addToSummary(TraceAnalysisResult result) throws IOException {
        TraceAnalyzer.AggregatedMetrics metrics = result.aggregatedMetrics();
        String configuration = "design=" + design;
        append("join_propagation", configuration, metrics.joinPropagationSeconds(), SECONDS);
        append("leave_propagation", configuration, metrics.leavePropagationSeconds(), SECONDS);
        append("recover_propagation", configuration, metrics.recoverPropagationSeconds(), SECONDS);
        append("join_ready_seconds", configuration, metrics.joinReadySeconds(), SECONDS);
        append("requests_failed_while_leaving", configuration, metrics.requestsFailedWhileLeaving(), REQUESTS);
        for (CaseKind kind : CaseKind.values()) {
            append("requests_retried", ofCase(kind), metrics.requestsRetriedByCase().get(kind), REQUESTS);
            append("requests_failed", ofCase(kind), metrics.requestsFailedByCase().get(kind), REQUESTS);
        }
        Map<CaseKind, List<MigrationAnalysis>> migrationsByCase = result.migrations().stream()
                .filter(MigrationAnalysis::counted)
                .collect(Collectors.groupingBy(MigrationAnalysis::caseKind));
        for (Map.Entry<CaseKind, List<MigrationAnalysis>> migrations : migrationsByCase.entrySet()) {
            String ofCase = ofCase(migrations.getKey());
            appendValues("migration_seconds", ofCase, migrations.getValue(),
                    migration -> Optional.of(migration.durationSeconds()), SECONDS);
            appendValues("migration_latency_p95", ofCase + ",window=" + DURING_MIGRATION, migrations.getValue(),
                    migration -> migration.migrationLatencyP95Millis().value(), MILLISECONDS);
            appendValues("migration_latency_p95", ofCase + ",window=" + BEFORE_COMMAND, migrations.getValue(),
                    migration -> migration.baselineLatencyP95Millis().value(), MILLISECONDS);
        }
    }

    private String ofCase(CaseKind kind) {
        return "design=" + design + ",case=" + name(kind);
    }

    private void append(String metric, String configuration, MetricValue<SummaryStats.Metrics> value, String unit) throws IOException {
        if (value.isUnavailable()) {
            LOGGER.warn("No {} for {}: {}", metric, configuration, value.unavailableReason().orElseThrow());
            return;
        }
        SummaryStats.appendToSummary(runDirectory.resolve(SummaryStats.FILE_NAME), metric, configuration, value.orElseThrow(), unit);
    }

    private void appendValues(String metric, String configuration, List<MigrationAnalysis> migrations,
                              Function<MigrationAnalysis, Optional<Double>> value, String unit) throws IOException {
        List<Double> values = migrations.stream().map(value).flatMap(Optional::stream).toList();
        append(metric, configuration, values.isEmpty()
                ? MetricValue.unavailable(MetricValue.UnavailableReason.INSUFFICIENT_SAMPLES)
                : MetricValue.calculated(SummaryStats.calculate(values)), unit);
    }

    private static String traceRow(TraceEvent event) {
        return String.join(FIELD_SEPARATOR, name(event.caseKind()), String.valueOf(event.repetition()), event.instance(),
                event.eventType().name().toLowerCase(Locale.ROOT), event.instant().toString(),
                String.format(Locale.ROOT, SECONDS_FORMAT, event.secondsSinceCommand()));
    }

    private static String routingRow(RoutingTimeline.NormalizedEntry entry) {
        return String.join(FIELD_SEPARATOR, entry.operatorInstant().toString(), entry.entry().gateway(),
                String.join(MEMBER_SEPARATOR, entry.entry().members()));
    }

    private static String name(CaseKind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }
}
