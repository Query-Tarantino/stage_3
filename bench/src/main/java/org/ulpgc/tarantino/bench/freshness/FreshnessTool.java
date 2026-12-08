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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code bench freshness <run directory> <gateway operational url> <workload directory>} times the updates of
 * {@code index-freshness} one book at a time (SPEC §9) into {@code freshness.csv} and its rows of {@code summary.csv};
 * {@code bench freshness <run directory>} summarises an existing {@code freshness.csv} again. The configuration is the
 * design of the run's {@code run_id}, {@code <…>-index-freshness-<design>-<commit>}, at {@code W4}. A book whose update
 * could not be timed, or a deployment that did not answer for a book, makes it fail after every other book is measured;
 * a backend that never shows a book is a result, counted in {@code freshness_failures}.
 */
public final class FreshnessTool {

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;
    static final Duration POLL = Duration.ofMillis(10);
    static final Duration GIVE_UP = Duration.ofSeconds(60);

    private static final Logger LOGGER = LoggerFactory.getLogger(FreshnessTool.class);
    private static final Pattern RUN_ID = Pattern.compile("\\d{8}-\\d{6}-index-freshness-(local|grid)-[0-9a-f]{7,40}");
    private static final String CONFIGURATION = "design=%s,config=W4";
    private static final int MEASURE_ARGUMENTS = 3;
    private static final int SUMMARISE_ARGUMENTS = 1;
    private static final int GATEWAY = 1;
    private static final int WORKLOAD = 2;

    private FreshnessTool() {
    }

    public static int run(List<String> args) {
        if (args.size() != MEASURE_ARGUMENTS && args.size() != SUMMARISE_ARGUMENTS) {
            LOGGER.error("Usage: bench freshness <run directory> [<gateway operational url> <workload directory>]");
            return WRONG_USAGE;
        }
        Path runDirectory = Path.of(args.getFirst());
        try {
            String configuration = configuration(runDirectory);
            if (args.size() == SUMMARISE_ARGUMENTS) {
                FreshnessReport.summarise(runDirectory, configuration, FreshnessReport.read(runDirectory));
                return DONE;
            }
            FreshnessProbe probe = new FreshnessProbe(new HttpFreshnessCluster(URI.create(args.get(GATEWAY))),
                    Clock.systemUTC(), POLL, GIVE_UP);
            return measure(runDirectory, configuration, Path.of(args.get(WORKLOAD)), probe);
        } catch (IOException | RuntimeException failed) {
            LOGGER.error("bench freshness failed: {}", failed.getMessage(), failed);
            return FAILED;
        }
    }

    /** {@code design=<design>,config=W4}, from the run's {@code run_id}. */
    static String configuration(Path runDirectory) {
        Matcher runId = RUN_ID.matcher(runDirectory.getFileName().toString());
        if (!runId.matches()) {
            throw new IllegalArgumentException(runDirectory + " is not an index-freshness run of one design");
        }
        return CONFIGURATION.formatted(runId.group(1));
    }

    static int measure(Path runDirectory, String configuration, Path workload, FreshnessProbe probe) throws IOException {
        List<FreshnessBook> books = BookTerms.select(workload);
        FreshnessReport.start(runDirectory);
        List<FreshnessRow> rows = new ArrayList<>();
        boolean complete = true;
        for (FreshnessBook book : books) {
            try {
                List<FreshnessRow> bookRows = probe.measure(book);
                FreshnessReport.append(runDirectory, bookRows);
                rows.addAll(bookRows);
                bookRows.forEach(row -> LOGGER.info("Book {} on {}: {}", book.bookId(), row.backend().workerId(), row.outcome()));
                complete &= bookRows.stream().noneMatch(FreshnessRow::unmeasured);
            } catch (RuntimeException failed) {
                LOGGER.error("Book {} was not measured: {}", book.bookId(), failed.getMessage(), failed);
                complete = false;
            }
        }
        FreshnessReport.summarise(runDirectory, configuration, rows);
        return complete ? DONE : FAILED;
    }
}
