package org.ulpgc.tarantino.bench.index;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.coordination.TransitionLogs;
import org.ulpgc.tarantino.bench.run.TrialName;
import org.ulpgc.tarantino.bench.stats.SummaryStats;
import org.ulpgc.tarantino.bench.throughput.ThroughputWindow;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code bench indexing <run dir> <trial>}: adds the indexing measures of one trial of block {@code comparison} to the
 * run's {@code summary.csv} (SPEC §9), under the trial's configuration, as {@code design=grid,config=W4}. The window runs
 * from the first claim to {@code INDEXING} to the last batch published, read from the transition lines that
 * {@code cluster/collect.sh} brought to {@code logs/<trial>/}. {@code index_throughput} counts the books published in it,
 * and {@code index_postings_throughput} the {@code posting_count} of the published batches, read from the MongoDB of
 * {@code TARANTINO_MONGO_URI}, so it runs before the next trial tears the deployment down. It reads only that variable:
 * the deployment's other variables reach {@code bench} too, and {@code TARANTINO_CANDIDATES=mirror} without the nodes'
 * {@code TARANTINO_MIRROR} is no configuration of a process. The window subtracts instants of two nodes; the manifest
 * keeps their clock offsets.
 */
public final class IndexingTool {

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;
    static final String INDEX_THROUGHPUT = "index_throughput";
    static final String INDEX_POSTINGS_THROUGHPUT = "index_postings_throughput";
    static final String BOOKS_PER_SECOND = "books/s";
    static final String POSTINGS_PER_SECOND = "postings/s";

    private static final Logger LOGGER = LoggerFactory.getLogger(IndexingTool.class);
    private static final int ARGUMENTS = 2;

    private IndexingTool() {
    }

    public static int run(List<String> args) {
        return run(args, System.getenv());
    }

    static int run(List<String> args, Map<String, String> environment) {
        if (args.size() != ARGUMENTS || !TrialName.isValid(args.get(1))) {
            LOGGER.error("Usage: bench indexing <run dir> <trial>");
            return WRONG_USAGE;
        }
        return run(Path.of(args.getFirst()), args.get(1),
                new MongoPublishedPostings(MongoDatabases.database(mongoUri(environment))));
    }

    static String mongoUri(Map<String, String> environment) {
        return Optional.ofNullable(environment.get(TarantinoConfig.MONGO_URI))
                .map(String::strip)
                .filter(uri -> !uri.isEmpty())
                .orElse(TarantinoConfig.DEFAULT_MONGO_URI);
    }

    static int run(Path runDirectory, String trial, PublishedPostings postings) {
        Optional<ThroughputWindow> window = IndexThroughput.of(
                TransitionLogs.under(runDirectory.resolve(TransitionLogs.FOLDER).resolve(trial)));
        if (window.isEmpty()) {
            LOGGER.error("Trial {} has no published batch in logs/{}, so it has no indexing measures", trial, trial);
            return FAILED;
        }
        try {
            long published = postings.count();
            Path summary = runDirectory.resolve(SummaryStats.FILE_NAME);
            String configuration = TrialName.configuration(trial);
            append(summary, INDEX_THROUGHPUT, configuration, window.get().booksPerSecond(), BOOKS_PER_SECOND);
            append(summary, INDEX_POSTINGS_THROUGHPUT, configuration, published / window.get().seconds(), POSTINGS_PER_SECOND);
            LOGGER.info("Trial {}: {} books and {} postings in {} s", trial, window.get().books(), published,
                    window.get().seconds());
            return DONE;
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Could not add the indexing measures of trial {}: {}", trial, e.getMessage());
            return FAILED;
        }
    }

    private static void append(Path summary, String metric, String configuration, double value, String unit) throws IOException {
        SummaryStats.appendToSummary(summary, metric, configuration, SummaryStats.calculate(List.of(value)), unit);
    }
}
