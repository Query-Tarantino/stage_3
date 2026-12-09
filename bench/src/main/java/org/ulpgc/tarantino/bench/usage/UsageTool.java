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

/**
 * {@code bench usage <run dir> [<trial>]} (SPEC §9, Resource use): adds to the run's {@code summary.csv} the CPU,
 * memory and network of every node and the CPU and memory of each of its processes, from what {@code bench record}
 * wrote under {@code nodes/}. With a trial of block {@code comparison}, one set per phase of the trial, under its
 * configuration and {@code phase=}; without one, in a fault run, one set per period of the fault (SPEC §8.4), under
 * its scenario and design and {@code period=}. Each set adds {@code node=} and, for a process, {@code process=}.
 */
public final class UsageTool {

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;

    private static final Logger LOGGER = LoggerFactory.getLogger(UsageTool.class);
    private static final int TRIAL_ARGUMENTS = 2;

    private record Scope(String configuration, String windowKey, List<UsageWindow> windows) {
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
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Could not add the resource use of {}: {}", runDirectory, e.getMessage());
            return FAILED;
        }
    }

    private static Scope trial(Path runDirectory, String trial) {
        return new Scope(TrialName.configuration(trial), "phase", UsageWindows.ofTrial(runDirectory, trial));
    }

    private static Scope fault(Path runDirectory) {
        FaultRun fault = FaultRun.read(runDirectory);
        return new Scope("scenario=" + fault.scenario() + ",design=" + fault.design(), "period",
                UsageWindows.ofFault(runDirectory, fault));
    }

    private static int report(Path runDirectory, Scope scope) throws IOException {
        List<NodeSamples> nodes = NodeSamples.of(runDirectory);
        if (scope.windows().isEmpty() || nodes.isEmpty()) {
            LOGGER.error("{} has {} windows and {} recorded nodes: no resource use to add", runDirectory,
                    scope.windows().size(), nodes.size());
            return FAILED;
        }
        Path summary = runDirectory.resolve(SummaryStats.FILE_NAME);
        for (UsageWindow window : scope.windows()) {
            for (NodeSamples node : nodes) {
                String configuration = scope.configuration() + "," + scope.windowKey() + "=" + window.label()
                        + ",node=" + node.node();
                append(summary, configuration, UsageFigures.ofNode(node.host(), window));
                UsageFigures.ofProcesses(node.processes(), window).forEach((process, figures) ->
                        append(summary, configuration + ",process=" + process, figures));
            }
        }
        LOGGER.info("Added the resource use of {} nodes in {} windows to {}", nodes.size(), scope.windows().size(), summary);
        return DONE;
    }

    private static void append(Path summary, String configuration, List<Figure> figures) {
        figures.forEach(figure -> {
            try {
                SummaryStats.appendToSummary(summary, figure.metric(), configuration,
                        SummaryStats.calculate(figure.values()), figure.unit());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }
}
