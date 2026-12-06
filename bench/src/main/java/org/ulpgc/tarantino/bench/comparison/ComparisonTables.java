package org.ulpgc.tarantino.bench.comparison;

import org.ulpgc.tarantino.bench.stats.SummaryStats;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The three tables of {@code bench comparison} (SPEC §9), from one value per repetition of every cell and metric.
 * {@code comparison.csv} has the {@code summary.csv} columns with {@code design} and {@code configuration} in front,
 * over the repetitions of {@code design-comparison} and {@code grid-backups}; its percentiles are nearest-rank over
 * those repetition values. {@code pairs.csv} puts {@code local} against {@code grid} in each configuration, and each
 * variant against the {@code W4} trials of {@code design-comparison} of its design. {@code scaling.csv} divides each
 * configuration's mean by that of {@code W1}, with {@code W2P4} as process scaling.
 */
final class ComparisonTables {

    static final String COMPARISON_HEADER = "design,configuration,metric,repetitions,mean,std_dev,ci_95,p50,p95,p99,unit";
    static final String PAIRS_HEADER = "experiment,design,configuration,metric,first,second,first_mean,second_mean,difference,ci_95,differ,unit";
    static final String SCALING_HEADER = "design,configuration,metric,mean,w1_mean,ratio,kind,unit";
    static final String LOCAL = "local";
    static final String GRID = "grid";
    static final String BASELINE = "W1";
    static final String PROCESS_SCALING = "W2P4";

    private static final List<String> CONFIGURATIONS = List.of(BASELINE, "W2", "W3", "W4", PROCESS_SCALING);
    private static final String BASELINE_KIND = "baseline";
    private static final String MACHINES = "machines";
    private static final String PROCESSES = "processes";
    private static final Comparator<Key> ORDER = Comparator
            .comparing((Key key) -> key.cell().experiment())
            .thenComparing(key -> configurationOrder(key.cell().configurationName()))
            .thenComparing(key -> key.cell().configuration())
            .thenComparing(key -> key.cell().design())
            .thenComparing(Key::metric);

    private final Map<Key, Series> series;

    private ComparisonTables(Map<Key, Series> series) {
        this.series = series;
    }

    static ComparisonTables of(List<Measurement> measurements) {
        Map<Key, Series> series = measurements.stream().collect(Collectors.groupingBy(
                measurement -> new Key(measurement.cell(), measurement.metric()), () -> new TreeMap<>(ORDER),
                Collectors.collectingAndThen(Collectors.toList(), Series::of)));
        return new ComparisonTables(series);
    }

    List<String> comparison() {
        return lines(COMPARISON_HEADER, series.entrySet().stream()
                .filter(entry -> entry.getKey().cell().experiment() == Experiment.DESIGN_COMPARISON
                        || entry.getKey().cell().experiment() == Experiment.GRID_BACKUPS)
                .map(entry -> comparisonLine(entry.getKey(), entry.getValue())));
    }

    List<String> pairs() {
        Stream<String> designs = series.keySet().stream()
                .filter(key -> key.cell().experiment() == Experiment.DESIGN_COMPARISON && LOCAL.equals(key.cell().design()))
                .flatMap(local -> pairLine(local, local.withDesign(GRID), LOCAL, GRID).stream());
        Stream<String> variants = series.keySet().stream()
                .filter(key -> key.cell().experiment().isVariant())
                .flatMap(variant -> pairLine(variant.ofBase(), variant, variant.ofBase().cell().configuration(),
                        variant.cell().configuration()).stream());
        return lines(PAIRS_HEADER, Stream.concat(designs, variants));
    }

    List<String> scaling() {
        return lines(SCALING_HEADER, series.keySet().stream()
                .filter(key -> key.cell().experiment() == Experiment.DESIGN_COMPARISON)
                .flatMap(key -> scalingLine(key).stream()));
    }

    private String comparisonLine(Key key, Series values) {
        SummaryStats.Metrics metrics = SummaryStats.calculate(values.values());
        return String.join(",", key.cell().design(), quoted(key.cell().configuration()), key.metric(),
                String.valueOf(metrics.count()), number(metrics.mean()), number(metrics.stdDev()), number(metrics.ci95()),
                number(metrics.p50()), number(metrics.p95()), number(metrics.p99()), values.unit());
    }

    private Optional<String> pairLine(Key firstKey, Key secondKey, String first, String second) {
        Series firstValues = series.get(firstKey);
        Series secondValues = series.get(secondKey);
        if (firstValues == null || secondValues == null) {
            return Optional.empty();
        }
        Difference difference = Difference.of(firstValues.values(), secondValues.values());
        return Optional.of(String.join(",", secondKey.cell().experiment().experimentName(), secondKey.cell().design(),
                quoted(secondKey.cell().configuration()), secondKey.metric(), quoted(first), quoted(second),
                number(difference.firstMean()), number(difference.secondMean()), number(difference.difference()),
                difference.ci95().map(ComparisonTables::number).orElse(""), difference.verdict(), secondValues.unit()));
    }

    private Optional<String> scalingLine(Key key) {
        Series baseline = series.get(key.atBaseline());
        if (baseline == null) {
            return Optional.empty();
        }
        double mean = mean(series.get(key).values());
        double baselineMean = mean(baseline.values());
        return Optional.of(String.join(",", key.cell().design(), quoted(key.cell().configuration()), key.metric(),
                number(mean), number(baselineMean), number(mean / baselineMean), kind(key.cell().configurationName()),
                baseline.unit()));
    }

    private static String kind(String configuration) {
        return switch (configuration) {
            case BASELINE -> BASELINE_KIND;
            case PROCESS_SCALING -> PROCESSES;
            default -> MACHINES;
        };
    }

    private static int configurationOrder(String configuration) {
        int order = CONFIGURATIONS.indexOf(configuration);
        return order < 0 ? CONFIGURATIONS.size() : order;
    }

    private static List<String> lines(String header, Stream<String> rows) {
        List<String> lines = new ArrayList<>();
        lines.add(header);
        rows.forEach(lines::add);
        return lines;
    }

    private static double mean(List<Double> values) {
        return values.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN);
    }

    private static String number(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static String quoted(String text) {
        return "\"" + text + "\"";
    }

    record Key(Cell cell, String metric) {

        Key withDesign(String design) {
            return new Key(new Cell(cell.experiment(), design, cell.configuration()), metric);
        }

        Key ofBase() {
            return new Key(cell.base(), metric);
        }

        Key atBaseline() {
            String others = cell.otherFactors();
            String configuration = others.isEmpty() ? BASELINE : BASELINE + "," + others;
            return new Key(new Cell(cell.experiment(), cell.design(), configuration), metric);
        }
    }

    record Series(String unit, List<Double> values) {

        static Series of(List<Measurement> measurements) {
            return new Series(measurements.getFirst().unit(), measurements.stream().map(Measurement::value).toList());
        }
    }
}
