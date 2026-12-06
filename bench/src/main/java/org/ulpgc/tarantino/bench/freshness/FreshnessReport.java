package org.ulpgc.tarantino.bench.freshness;

import org.ulpgc.tarantino.bench.stats.SummaryStats;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What {@code bench freshness} leaves in its run (SPEC §9): {@code freshness.csv}, one row per book and eligible
 * backend, and three rows of {@code summary.csv}. {@code index_freshness} pools the counted difference of every
 * backend that showed its book; {@code index_freshness_all} takes, for each book every eligible backend showed, the
 * last of them; {@code freshness_failures} counts the backends that gave up.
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

    public static void write(Path runDirectory, String configuration, List<FreshnessRow> rows) throws IOException {
        Files.write(runDirectory.resolve(FILE_NAME),
                Stream.concat(Stream.of(FreshnessRow.HEADER), rows.stream().map(FreshnessRow::csvLine)).toList());
        Path summary = runDirectory.resolve(SummaryStats.FILE_NAME);
        SummaryStats.appendToSummary(summary, INDEX_FRESHNESS, configuration, SummaryStats.calculate(perBackend(rows)), MILLISECONDS);
        SummaryStats.appendToSummary(summary, INDEX_FRESHNESS_ALL, configuration, SummaryStats.calculate(perBook(rows)), MILLISECONDS);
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

    private static Optional<Duration> lastToShow(Collection<FreshnessRow> bookRows) {
        if (!bookRows.stream().allMatch(FreshnessRow::visible)) {
            return Optional.empty();
        }
        return bookRows.stream().flatMap(row -> row.countedDifference().stream()).max(Duration::compareTo);
    }
}
