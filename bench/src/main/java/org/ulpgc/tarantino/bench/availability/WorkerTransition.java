package org.ulpgc.tarantino.bench.availability;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.coordination.TransitionLine;
import org.ulpgc.tarantino.bench.coordination.TransitionLogs;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.model.BookStatus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A transition line (SPEC §4.8) of {@code logs/<node>/<process>.log} with the worker and node that wrote it, and its
 * {@code at} moved from that node's clock onto the operator machine's.
 */
record WorkerTransition(TransitionLine transition, String worker, String node, Instant at) {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkerTransition.class);
    private static final String START = "transition entity=";
    private static final Pattern WORKER = Pattern.compile("\\sworker=(\\S+)");
    private static final Pattern NODE = Pattern.compile("\\snode=(\\S+)");
    private static final String LOG_SUFFIX = ".log";
    private static final int NODE_AND_PROCESS_DEPTH = 2;

    /** Every transition line of the run, by their instant on the operator machine. */
    static List<WorkerTransition> of(Path runDirectory, RunNodes nodes) {
        Path logs = runDirectory.resolve(TransitionLogs.FOLDER);
        if (!Files.isDirectory(logs)) {
            LOGGER.warn("{} has no {}: no figure from the transition lines", runDirectory, TransitionLogs.FOLDER);
            return List.of();
        }
        try (Stream<Path> files = Files.walk(logs, NODE_AND_PROCESS_DEPTH)) {
            return files.filter(file -> logs.relativize(file).getNameCount() == NODE_AND_PROCESS_DEPTH)
                    .filter(file -> file.getFileName().toString().endsWith(LOG_SUFFIX))
                    .flatMap(WorkerTransition::lines)
                    .flatMap(line -> parse(line, nodes).stream())
                    .sorted(Comparator.comparing(WorkerTransition::at))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Optional<WorkerTransition> parse(String logLine, RunNodes nodes) {
        int start = logLine.indexOf(START);
        if (start < 0) {
            return Optional.empty();
        }
        String fields = logLine.substring(start);
        Matcher worker = WORKER.matcher(fields);
        Matcher node = NODE.matcher(fields);
        if (!worker.find() || !node.find()) {
            return Optional.empty();
        }
        return TransitionLine.parse(fields).filter(transition -> transition.at() != null)
                .map(transition -> new WorkerTransition(transition, worker.group(1), node.group(1),
                        nodes.onOperator(node.group(1), transition.at())));
    }

    boolean movesTo(String state) {
        return state.equals(transition.to()) && !state.equals(transition.from());
    }

    boolean isBookLine() {
        return transition.isBook();
    }

    boolean isBatchLine() {
        return transition.isBatch();
    }

    /** A claim of work (SPEC §5.1): a book taken to download or to index, or a batch taken to write. */
    boolean isClaim() {
        return isBookLine() && (movesTo(BookStatus.DOWNLOADING.name()) || movesTo(BookStatus.INDEXING.name()))
                || isBatchLine() && movesTo(BatchStatus.WRITING.name());
    }

    private static Stream<String> lines(Path log) {
        try {
            return Files.readAllLines(log).stream();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
