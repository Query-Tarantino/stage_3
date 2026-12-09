package org.ulpgc.tarantino.bench.usage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.fault.FaultRun;
import org.ulpgc.tarantino.bench.run.TrialName;
import org.ulpgc.tarantino.bench.stats.SummaryStats;
import org.ulpgc.tarantino.bench.usage.UsageFigures.Figure;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * {@code bench usage <run dir> [<trial>]} (SPEC §9, Resource use): adds to the run's {@code summary.csv} the CPU,
 * memory and network of every node and the CPU and memory of each of its processes, from what {@code bench record}
 * wrote under {@code nodes/}. With a trial of block {@code comparison}, one set per window of the trial, under its
 * configuration; without one, in a fault run, one set per period of the fault (SPEC §8.4), under its scenario and
 * design. Each set adds the window's label, {@code node=} and, for a process, {@code process=}. It fails when it adds
 * nothing.
 */
public final class UsageTool {

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;

    private static final Logger LOGGER = LoggerFactory.getLogger(UsageTool.class);
    private static final String LABEL_SEPARATOR = ",";
    private static final String NODE = ",node=";
    private static final String PROCESS = ",process=";
    private static final int TRIAL_ARGUMENTS = 2;

    private record Scope(String configuration, List<UsageWindow> windows) {
    }

    private UsageTool() {
    }

    public static int run(List<String> args) {
        if (args.isEmpty() || args.size() > TRIAL_ARGUMENTS
                || (args.size() == TRIAL_ARGUMENTS && !TrialName.isValid(args.get(1)))) {
            LOGGER.error("Usage: bench usage <run dir> [<trial>]");
            return WRONG_USAGE;
        }
        Path runDirectory = Path.of(args.getFirst());
        try {
            Scope scope = args.size() == TRIAL_ARGUMENTS ? trial(runDirectory, args.get(1)) : fault(runDirectory);
            return report(runDirectory, scope);
        } catch (RuntimeException e) {
            LOGGER.error("Could not add the resource use of {}: {}", runDirectory, e.getMessage());
            return FAILED;
        }
    }

    private static Scope trial(Path runDirectory, String trial) {
        return new Scope(TrialName.configuration(trial), UsageWindows.ofTrial(runDirectory, trial));
    }

    private static Scope fault(Path runDirectory) {
        FaultRun fault = FaultRun.read(runDirectory);
        if (fault.failedAt() == null || fault.restoredAt() == null) {
            throw new IllegalStateException(FaultRun.FILE_NAME + " has no failed_at or restored_at");
        }
        return new Scope(fault.summaryConfiguration(), UsageWindows.ofFault(runDirectory, fault));
    }

    private static int report(Path runDirectory, Scope scope) {
        Path summary = runDirectory.resolve(SummaryStats.FILE_NAME);
        List<NodeSamples> nodes = NodeSamples.of(runDirectory);
        long added = scope.windows().stream()
                .flatMap(window -> nodes.stream().map(node -> addNode(summary, scope, window, node)))
                .mapToLong(Long::longValue).sum();
        if (added == 0) {
            LOGGER.error("{} has {} windows and no samples inside them: no resource use added", runDirectory,
                    scope.windows().size());
            return FAILED;
        }
        LOGGER.info("Added {} resource figures of {} windows to {}", added, scope.windows().size(), summary);
        return DONE;
    }

    private static long addNode(Path summary, Scope scope, UsageWindow window, NodeSamples node) {
        String configuration = scope.configuration() + LABEL_SEPARATOR + window.label() + NODE + node.node();
        List<Figure> nodeFigures = UsageFigures.ofNode(node.host(), window);
        if (nodeFigures.isEmpty()) {
            LOGGER.warn("Node {} has no host sample in {}", node.node(), window.label());
        }
        Map<String, List<Figure>> processes = UsageFigures.ofProcesses(node.processes(), window);
        append(summary, configuration, nodeFigures);
        processes.forEach((process, figures) -> append(summary, configuration + PROCESS + process, figures));
        return nodeFigures.size() + processes.values().stream().mapToLong(List::size).sum();
    }

    private static void append(Path summary, String configuration, List<Figure> figures) {
        figures.forEach(figure -> {
            try {
                SummaryStats.appendToSummary(summary, figure.metric(), configuration,
                        SummaryStats.calculate(List.of(figure.value())), figure.unit());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }
}
