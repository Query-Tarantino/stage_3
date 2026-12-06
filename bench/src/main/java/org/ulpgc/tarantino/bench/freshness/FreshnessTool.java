package org.ulpgc.tarantino.bench.freshness;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code bench freshness <run directory> <configuration> <gateway operational url> <workload directory>}: times the
 * updates of {@code index-freshness} one book at a time (SPEC §9) and writes {@code freshness.csv} and its rows of
 * {@code summary.csv}. It fails when a book's update is never acknowledged, because then nothing of it can be timed;
 * a backend that never shows a book is a result, counted in {@code freshness_failures}.
 */
public final class FreshnessTool {

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;
    static final Duration POLL = Duration.ofMillis(10);
    static final Duration GIVE_UP = Duration.ofSeconds(60);

    private static final Logger LOGGER = LoggerFactory.getLogger(FreshnessTool.class);
    private static final int ARGUMENTS = 4;

    private FreshnessTool() {
    }

    public static int run(List<String> args) {
        if (args.size() != ARGUMENTS) {
            LOGGER.error("Usage: bench freshness <run directory> <configuration> <gateway operational url> <workload directory>");
            return WRONG_USAGE;
        }
        FreshnessCluster cluster = new HttpFreshnessCluster(URI.create(args.get(2)));
        return measure(Path.of(args.get(0)), args.get(1), Path.of(args.get(3)),
                new FreshnessProbe(cluster, Clock.systemUTC(), POLL, GIVE_UP));
    }

    static int measure(Path runDirectory, String configuration, Path workload, FreshnessProbe probe) {
        try {
            List<FreshnessRow> rows = new ArrayList<>();
            for (FreshnessBook book : BookTerms.select(workload)) {
                List<FreshnessRow> bookRows = probe.measure(book);
                bookRows.forEach(row -> LOGGER.info("Book {} on {}: {}", book.bookId(), row.backend().workerId(), row.outcome()));
                rows.addAll(bookRows);
            }
            FreshnessReport.write(runDirectory, configuration, rows);
            return rows.stream().anyMatch(row -> FreshnessRow.NOT_PUBLISHED.equals(row.outcome())) ? FAILED : DONE;
        } catch (IOException | RuntimeException failed) {
            LOGGER.error("bench freshness failed: {}", failed.getMessage(), failed);
            return FAILED;
        }
    }
}
