package org.ulpgc.tarantino.bench.logs;

import org.ulpgc.tarantino.bench.coordination.TransitionLine;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.model.BookStatus;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A transition line (SPEC §4.8) of {@code logs/<node>/<process>.log} with the worker and node that wrote it, and its
 * {@code at} moved from that node's clock onto the operator machine's.
 */
public record WorkerTransition(TransitionLine transition, String worker, String node, Instant at) {

    private static final String START = "transition entity=";
    private static final Pattern WORKER = Pattern.compile("\\sworker=(\\S+)");
    private static final Pattern NODE = Pattern.compile("\\snode=(\\S+)");

    /** The transition lines among {@code logLines}, by their instant on the operator machine. */
    public static List<WorkerTransition> of(List<String> logLines, RunNodes nodes) {
        return logLines.stream()
                .flatMap(line -> parse(line, nodes).stream())
                .sorted(Comparator.comparing(WorkerTransition::at))
                .toList();
    }

    public static Optional<WorkerTransition> parse(String logLine, RunNodes nodes) {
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

    public boolean movesTo(String state) {
        return state.equals(transition.to()) && !state.equals(transition.from());
    }

    public boolean isBookLine() {
        return transition.isBook();
    }

    public boolean isBatchLine() {
        return transition.isBatch();
    }

    /** A claim of work (SPEC §5.1): a book taken to download or to index, or a batch taken to write. */
    public boolean isClaim() {
        return isBookLine() && (movesTo(BookStatus.DOWNLOADING.name()) || movesTo(BookStatus.INDEXING.name()))
                || isBatchLine() && movesTo(BatchStatus.WRITING.name());
    }
}
