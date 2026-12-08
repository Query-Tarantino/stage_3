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
 * over the repetitions of {@code design-comparison} and {@code grid-backups}: the mean, standard deviation and CI over
 * the repetition values, and the percentiles nearest-rank over the pooled raw values, left empty for a metric without
 * them. {@code pairs.csv} puts {@code local} against {@code grid} in each configuration, and each variant against the
 * {@code W4} trials of {@code design-comparison} of its design. {@code scaling.csv} divides the mean of each
 * configuration but {@code W1} by that of {@code W1}, as scaling by machines or, for {@code W2P4}, by processes; the
 * ratio is empty when the mean of {@code W1} is 0.
 */
final class ComparisonTables {

    static final String COMPARISON_HEADER = "design,configuration,metric,repetitions,mean,std_dev,ci_95,p50,p95,p99,unit";
    static final String PAIRS_HEADER = "experiment,design,configuration,metric,first,second,first_mean,second_mean,difference,ci_95,differ,unit";
    static final String SCALING_HEADER = "design,configuration,metric,mean,w1_mean,ratio,kind,unit";

    private static final String MACHINES = "machines";
    private static final String PROCESSES = "processes";
    private static final String COLUMN_SEPARATOR = ",";
    private static final String NUMBER = "%.2f";
    private static final String QUOTE = "\"";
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
        return new ComparisonTables(measurements.stream().collect(Collectors.groupingBy(
                measurement -> new Key(measurement.cell(), measurement.metric()), () -> new TreeMap<>(ORDER),
                Collectors.collectingAndThen(Collectors.toList(), Series::of))));
    }

    List<String> comparison() {
        return lines(COMPARISON_HEADER, series.entrySet().stream()
                .filter(entry -> entry.getKey().cell().experiment() == Experiment.DESIGN_COMPARISON
                        || entry.getKey().cell().experiment() == Experiment.GRID_BACKUPS)
                .map(entry -> comparisonLine(entry.getKey(), entry.getValue())));
    }

    List<String> pairs() {
        Stream<String> designs = series.keySet().stream()
                .filter(key -> key.cell().experiment() == Experiment.DESIGN_COMPARISON && Experiment.LOCAL.equals(key.cell().design()))
                .flatMap(local -> pairLine(local, local.withDesign(Experiment.GRID), "", Experiment.LOCAL, Experiment.GRID).stream());
        Stream<String> variants = series.keySet().stream()
                .filter(key -> key.cell().experiment().isVariant())
                .flatMap(variant -> pairLine(variant.ofBase(), variant, variant.cell().design(),
                        variant.ofBase().cell().configuration(), variant.cell().configuration()).stream());
        return lines(PAIRS_HEADER, Stream.concat(designs, variants));
    }

    List<String> scaling() {
        return lines(SCALING_HEADER, series.keySet().stream()
                .filter(key -> key.cell().experiment() == Experiment.DESIGN_COMPARISON)
                .filter(key -> !Experiment.BASELINE.equals(key.cell().configurationName()))
                .flatMap(key -> scalingLine(key).stream()));
    }

    private String comparisonLine(Key key, Series values) {
        boolean pooled = !values.pooled().isEmpty();
        SummaryStats.Metrics metrics = pooled
                ? SummaryStats.overRepetitions(values.values(), values.pooled())
                : SummaryStats.calculate(values.values());
        return String.join(COLUMN_SEPARATOR, key.cell().design(), quoted(key.cell().configuration()), key.metric(),
                String.valueOf(metrics.count()), number(metrics.mean()), number(metrics.stdDev()), number(metrics.ci95()),
                pooled ? number(metrics.p50()) : "", pooled ? number(metrics.p95()) : "", pooled ? number(metrics.p99()) : "",
                values.unit());
    }

    private Optional<String> pairLine(Key firstKey, Key secondKey, String design, String first, String second) {
        Series firstValues = series.get(firstKey);
        Series secondValues = series.get(secondKey);
        if (firstValues == null || secondValues == null) {
            return Optional.empty();
        }
        Difference difference = Difference.of(firstValues.values(), secondValues.values());
        return Optional.of(String.join(COLUMN_SEPARATOR, secondKey.cell().experiment().experimentName(), design,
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
        String ratio = baselineMean == 0 ? "" : number(mean / baselineMean);
        String kind = Experiment.PROCESS_SCALING.equals(key.cell().configurationName()) ? PROCESSES : MACHINES;
        return Optional.of(String.join(COLUMN_SEPARATOR, key.cell().design(), quoted(key.cell().configuration()), key.metric(),
                number(mean), number(baselineMean), ratio, kind, baseline.unit()));
    }

    private static int configurationOrder(String configuration) {
        int order = Experiment.CONFIGURATIONS.indexOf(configuration);
        return order < 0 ? Experiment.CONFIGURATIONS.size() : order;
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
        return String.format(Locale.ROOT, NUMBER, value);
    }

    private static String quoted(String text) {
        return QUOTE + text + QUOTE;
    }

    record Key(Cell cell, String metric) {

        Key withDesign(String design) {
            return new Key(new Cell(cell.experiment(), design, cell.configuration()), metric);
        }

        Key ofBase() {
            return new Key(cell.base(), metric);
        }

        Key atBaseline() {
            return new Key(cell.at(Experiment.BASELINE), metric);
        }
    }

    record Series(String unit, List<Double> values, List<Double> pooled) {

        static Series of(List<Measurement> measurements) {
            return new Series(measurements.getFirst().unit(), measurements.stream().map(Measurement::value).toList(),
                    measurements.stream().flatMap(measurement -> measurement.pooled().stream()).toList());
        }
    }
}
