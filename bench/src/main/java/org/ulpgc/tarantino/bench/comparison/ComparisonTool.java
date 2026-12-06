package org.ulpgc.tarantino.bench.comparison;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code bench comparison <output run directory> <run directory>…}: reads every run of block {@code comparison}, each
 * holding one repetition, and writes {@code comparison.csv}, {@code pairs.csv}, {@code scaling.csv} and, for design
 * {@code grid}, {@code tasks/} into the output run (SPEC §9). It only reads runs, so it runs on any computer.
 */
public final class ComparisonTool {

    public static final String COMPARISON = "comparison.csv";
    public static final String PAIRS = "pairs.csv";
    public static final String SCALING = "scaling.csv";

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;

    private static final Logger LOGGER = LoggerFactory.getLogger(ComparisonTool.class);
    private static final int MINIMUM_ARGUMENTS = 2;

    private ComparisonTool() {
    }

    public static int run(List<String> args) {
        if (args.size() < MINIMUM_ARGUMENTS) {
            LOGGER.error("Usage: bench comparison <output run directory> <run directory>...");
            return WRONG_USAGE;
        }
        Path output = Path.of(args.getFirst());
        List<Path> runs = args.subList(1, args.size()).stream().map(Path::of).toList();
        try {
            write(output, runs);
            return DONE;
        } catch (IOException | RuntimeException failed) {
            LOGGER.error("bench comparison failed: {}", failed.getMessage(), failed);
            return FAILED;
        }
    }

    static void write(Path output, List<Path> runs) throws IOException {
        Files.createDirectories(output);
        List<Measurement> measurements = new ArrayList<>(BlockRuns.read(runs));
        measurements.addAll(RemoteTasks.write(runs, output));
        ComparisonTables tables = ComparisonTables.of(measurements);
        Files.write(output.resolve(COMPARISON), tables.comparison());
        Files.write(output.resolve(PAIRS), tables.pairs());
        Files.write(output.resolve(SCALING), tables.scaling());
        LOGGER.info("Compared {} values of {} runs into {}", measurements.size(), runs.size(), output);
    }
}
