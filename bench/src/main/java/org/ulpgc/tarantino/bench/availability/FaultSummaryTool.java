package org.ulpgc.tarantino.bench.availability;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.manifest.CommandRunner;
import org.ulpgc.tarantino.bench.manifest.GitState;
import org.ulpgc.tarantino.bench.manifest.HostInfo;
import org.ulpgc.tarantino.bench.manifest.Manifest;
import org.ulpgc.tarantino.bench.manifest.ProcessCommandRunner;
import org.ulpgc.tarantino.bench.run.RunContext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * {@code bench fault-summary <run dir>…}: one row per fault run it is given into {@code fault-summary.csv} (SPEC §8.5),
 * the table of losses tested, interruptions and data loss per design that the report states (PDF §5.3). It writes into
 * a run of its own, {@code <…>-fault-summary-<commit>}, next to the runs it read, whose manifest's command lists them,
 * and only after every run it was given has been read, so a run that is not complete leaves no partial summary.
 */
public final class FaultSummaryTool {

    static final String FILE_NAME = "fault-summary.csv";
    static final String EXPERIMENT = "fault-summary";

    private static final Logger LOGGER = LoggerFactory.getLogger(FaultSummaryTool.class);
    private static final int DONE = 0;
    private static final int FAILED = 1;
    private static final int WRONG_USAGE = 2;
    private static final List<String> COMMAND = List.of("bench", EXPERIMENT);
    private static final int NO_CLIENTS = 0;
    private static final String LINE_END = "\n";

    private FaultSummaryTool() {
    }

    public static int run(List<String> args) {
        if (args.isEmpty()) {
            LOGGER.error("Usage: bench fault-summary <run dir>...");
            return WRONG_USAGE;
        }
        try {
            summarize(args.stream().map(Path::of).toList(), new ProcessCommandRunner());
            return DONE;
        } catch (IOException | RuntimeException failed) {
            LOGGER.error("bench fault-summary failed: {}", failed.getMessage());
            return FAILED;
        }
    }

    /** Summarizes the fault runs into a new run beside them and returns its directory. */
    static Path summarize(List<Path> runs, CommandRunner runner) throws IOException {
        List<String> rows = runs.stream().map(FaultSummaryRow::of).map(FaultSummaryRow::csv).toList();
        Path runsDirectory = runs.getFirst().toAbsolutePath().getParent();
        GitState git = GitState.of(runner);
        RunContext run = RunContext.of(EXPERIMENT, git.commit(), runsDirectory);
        List<String> command = Stream.concat(COMMAND.stream(), runs.stream().map(Path::toString)).toList();
        Manifest manifest = new Manifest(run.runId(), git, command, Instant.now(), null, HostInfo.of(runner, runsDirectory),
                null, Map.of(), null, List.of(), Map.of(), NO_CLIENTS, List.of());
        manifest.writeTo(run.runDirectory());
        write(run.runDirectory().resolve(FILE_NAME), Stream.concat(Stream.of(FaultSummaryRow.HEADER), rows.stream()).toList());
        manifest.withEnd(Instant.now()).writeTo(run.runDirectory());
        LOGGER.info("Summarized {} fault runs into {}", runs.size(), run.runId());
        return run.runDirectory();
    }

    private static void write(Path file, List<String> lines) {
        try {
            Files.writeString(file, String.join(LINE_END, lines) + LINE_END);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
