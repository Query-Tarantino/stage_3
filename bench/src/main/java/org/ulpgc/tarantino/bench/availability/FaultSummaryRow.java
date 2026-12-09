package org.ulpgc.tarantino.bench.availability;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.bench.fault.FaultRun;
import org.ulpgc.tarantino.bench.integrity.IntegrityReport;
import org.ulpgc.tarantino.bench.stats.SummaryStats;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * One fault run in {@code fault-summary.csv} (SPEC §8.5): its scenario and failure from {@code fault.json}; whether it
 * had an observed interruption, by §8.4, from the figures {@code bench availability} wrote into its
 * {@code summary.csv}; and whether its {@code integrity.json} lists any data loss.
 */
record FaultSummaryRow(String scenario, String design, String runId, String configuration, int nodesLost,
                       String failureKind, boolean withinTolerance, boolean interruption, boolean dataLoss) {

    static final String HEADER = "scenario,design,run_id,configuration,nodes_lost,failure_kind,within_tolerance,interruption,data_loss";

    private static final Set<String> INTERRUPTION_METRICS = Set.of(PeriodFigures.UNAVAILABLE_SECONDS,
            PeriodFigures.REQUESTS_FAILED, PeriodFigures.REQUESTS_TIMEOUT);
    private static final Pattern SUMMARY_ROW = Pattern.compile("^([a-z_0-9]+),\"[^\"]*\",(-?[0-9.]+),");
    private static final String DATA_LOSS = "data_loss";
    private static final String YES = "yes";
    private static final String NO = "no";
    private static final String SEPARATOR = ",";

    static FaultSummaryRow of(Path runDirectory) {
        FaultRun fault = FaultRun.read(runDirectory);
        return new FaultSummaryRow(fault.scenario(), fault.design(), runDirectory.getFileName().toString(), fault.configuration(),
                fault.stoppedNodes().size(), fault.failureKind(), fault.withinTolerance(), interruption(runDirectory),
                dataLoss(runDirectory));
    }

    String csv() {
        return Stream.of(scenario, design, runId, configuration, String.valueOf(nodesLost), failureKind,
                answer(withinTolerance), answer(interruption), answer(dataLoss)).collect(Collectors.joining(SEPARATOR));
    }

    private static boolean interruption(Path runDirectory) {
        List<Matcher> figures = lines(runDirectory.resolve(SummaryStats.FILE_NAME)).stream()
                .map(SUMMARY_ROW::matcher)
                .filter(Matcher::find)
                .filter(row -> INTERRUPTION_METRICS.contains(row.group(1)))
                .toList();
        if (figures.isEmpty()) {
            throw new IllegalStateException(runDirectory + " has no " + INTERRUPTION_METRICS + " in its " + SummaryStats.FILE_NAME
                    + ": run bench availability on it first");
        }
        return figures.stream().anyMatch(row -> Double.parseDouble(row.group(2)) > 0);
    }

    private static boolean dataLoss(Path runDirectory) {
        Path integrity = runDirectory.resolve(IntegrityReport.FILE_NAME);
        JsonNode report = read(integrity);
        if (!report.has(DATA_LOSS)) {
            throw new IllegalStateException(integrity + " has no " + DATA_LOSS);
        }
        return report.path(DATA_LOSS).asBoolean();
    }

    private static String answer(boolean value) {
        return value ? YES : NO;
    }

    private static List<String> lines(Path file) {
        try {
            return Files.readAllLines(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JsonNode read(Path file) {
        try {
            return TarantinoJson.mapper().readTree(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
