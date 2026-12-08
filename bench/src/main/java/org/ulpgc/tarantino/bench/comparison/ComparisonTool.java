package org.ulpgc.tarantino.bench.comparison;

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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * {@code bench comparison <run directory>…}: reads every run of block {@code comparison}, each holding one repetition
 * and all from one commit, and writes {@code comparison.csv}, {@code pairs.csv}, {@code scaling.csv} and, for design
 * {@code grid}, {@code tasks/} into a run of its own, {@code <…>-comparison-<commit>}, next to the runs it read (SPEC
 * §9); a comparison that fails removes that run. Its manifest names this computer and its own commit, and its command
 * lists the {@code run_id}s it read, each of which ends in the block's commit. It only reads runs, so it runs on any
 * computer.
 */
public final class ComparisonTool {

    public static final String COMPARISON = "comparison.csv";
    public static final String PAIRS = "pairs.csv";
    public static final String SCALING = "scaling.csv";

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;
    static final String EXPERIMENT = "comparison";

    private static final Logger LOGGER = LoggerFactory.getLogger(ComparisonTool.class);
    private static final List<String> COMMAND = List.of("bench", EXPERIMENT);
    private static final int NO_CLIENTS = 0;

    private ComparisonTool() {
    }

    public static int run(List<String> args) {
        if (args.isEmpty()) {
            LOGGER.error("Usage: bench comparison <run directory>...");
            return WRONG_USAGE;
        }
        try {
            compare(args.stream().map(Path::of).toList(), new ProcessCommandRunner());
            return DONE;
        } catch (IOException | RuntimeException failed) {
            LOGGER.error("bench comparison failed: {}", failed.getMessage(), failed);
            return FAILED;
        }
    }

    /** Compares the runs into a new run beside them and returns its directory. */
    static Path compare(List<Path> runs, CommandRunner runner) throws IOException {
        String blockCommit = BlockRuns.commit(runs);
        List<Measurement> measurements = new ArrayList<>(BlockRuns.read(runs));
        Path runsDirectory = runs.getFirst().toAbsolutePath().getParent();
        GitState git = GitState.of(runner);
        List<String> command = Stream.concat(COMMAND.stream(), runs.stream().map(Path::toString)).toList();
        RunContext run = RunContext.of(EXPERIMENT, git.commit(), runsDirectory);
        try {
            Manifest manifest = new Manifest(run.runId(), git, command, Instant.now(), null, HostInfo.of(runner, runsDirectory),
                    null, Map.of(), null, List.of(), Map.of(), NO_CLIENTS, List.of());
            manifest.writeTo(run.runDirectory());
            measurements.addAll(RemoteTasks.write(runs, run.runDirectory()));
            ComparisonTables tables = ComparisonTables.of(measurements);
            Files.write(run.runDirectory().resolve(COMPARISON), tables.comparison());
            Files.write(run.runDirectory().resolve(PAIRS), tables.pairs());
            Files.write(run.runDirectory().resolve(SCALING), tables.scaling());
            manifest.withEnd(Instant.now()).writeTo(run.runDirectory());
        } catch (IOException | RuntimeException failed) {
            delete(run.runDirectory(), failed);
            throw failed;
        }
        LOGGER.info("Compared {} values of {} runs of commit {} into {}", measurements.size(), runs.size(), blockCommit, run.runId());
        return run.runDirectory();
    }

    /**
     * Removes a comparison run that failed halfway, so no partial run sits next to the official ones; a failure to remove
     * it is added to the original failure instead of hiding it.
     */
    private static void delete(Path runDirectory, Exception failed) {
        try (Stream<Path> paths = Files.walk(runDirectory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        } catch (IOException | UncheckedIOException notRemoved) {
            failed.addSuppressed(notRemoved);
        }
    }
}
