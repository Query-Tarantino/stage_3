package org.ulpgc.tarantino.bench.freshness;

import org.ulpgc.tarantino.bench.stats.SummaryStats;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * What {@code bench freshness} leaves in its run (SPEC §9): {@code freshness.csv}, one row per book and eligible
 * backend, appended as each book finishes so a failure later keeps it, and the freshness rows of {@code summary.csv}.
 * {@code index_freshness} pools the counted difference of every backend that showed its book; {@code index_freshness_all}
 * takes, for each book every eligible backend showed, the last of them; {@code freshness_failures} counts the backends
 * that gave up. A metric with no value is left out rather than written as 0.
 */
public final class FreshnessReport {

    public static final String FILE_NAME = "freshness.csv";

    static final String INDEX_FRESHNESS = "index_freshness";
    static final String INDEX_FRESHNESS_ALL = "index_freshness_all";
    static final String FRESHNESS_FAILURES = "freshness_failures";

    private static final String MILLISECONDS = "ms";
    private static final String BACKENDS = "backends";

    private FreshnessReport() {
    }

    /** Starts {@code freshness.csv} with its header. */
    public static void start(Path runDirectory) throws IOException {
        Files.write(runDirectory.resolve(FILE_NAME), List.of(FreshnessRow.HEADER));
    }

    /** Appends the rows of one book to {@code freshness.csv}. */
    public static void append(Path runDirectory, List<FreshnessRow> bookRows) throws IOException {
        Files.write(runDirectory.resolve(FILE_NAME), bookRows.stream().map(FreshnessRow::csvLine).toList(),
                StandardOpenOption.APPEND);
    }

    /** The rows of an existing {@code freshness.csv}. */
    public static List<FreshnessRow> read(Path runDirectory) throws IOException {
        return Files.readAllLines(runDirectory.resolve(FILE_NAME)).stream().skip(1).map(FreshnessRow::parse).toList();
    }

    /** Appends the freshness rows of {@code summary.csv} for the configuration. */
    public static void summarise(Path runDirectory, String configuration, List<FreshnessRow> rows) throws IOException {
        Path summary = runDirectory.resolve(SummaryStats.FILE_NAME);
        appendIfAny(summary, INDEX_FRESHNESS, configuration, perBackend(rows));
        appendIfAny(summary, INDEX_FRESHNESS_ALL, configuration, perBook(rows));
        SummaryStats.appendToSummary(summary, FRESHNESS_FAILURES, configuration,
                SummaryStats.calculate(List.of(failures(rows))), BACKENDS);
    }

    static List<Long> perBackend(List<FreshnessRow> rows) {
        return rows.stream().flatMap(row -> row.countedDifference().stream()).map(Duration::toMillis).toList();
    }

    static List<Long> perBook(List<FreshnessRow> rows) {
        Map<Integer, List<FreshnessRow>> byBook = rows.stream().collect(Collectors.groupingBy(row -> row.book().bookId()));
        return byBook.values().stream()
                .flatMap(bookRows -> lastToShow(bookRows).stream())
                .map(Duration::toMillis)
                .toList();
    }

    static long failures(List<FreshnessRow> rows) {
        return rows.stream().filter(row -> FreshnessRow.NOT_VISIBLE.equals(row.outcome())).count();
    }

    private static void appendIfAny(Path summary, String metric, String configuration, List<Long> values) throws IOException {
        if (!values.isEmpty()) {
            SummaryStats.appendToSummary(summary, metric, configuration, SummaryStats.calculate(values), MILLISECONDS);
        }
    }

    private static Optional<Duration> lastToShow(Collection<FreshnessRow> bookRows) {
        if (!bookRows.stream().allMatch(FreshnessRow::visible)) {
            return Optional.empty();
        }
        return bookRows.stream().flatMap(row -> row.countedDifference().stream()).max(Duration::compareTo);
    }
}
