package org.ulpgc.tarantino.bench.comparison;

import org.ulpgc.tarantino.bench.stats.SummaryStats;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the runs of block {@code comparison}. {@code all.sh} runs each script with {@code --repetition <n>}, so each
 * run holds one repetition of each of its configurations and the mean of a {@code summary.csv} row is that repetition's
 * value (SPEC §9).
 */
final class BlockRuns {

    private static final Pattern ROW = Pattern.compile("([^,]+),\"([^\"]*)\",([^,]+),[^,]*,[^,]*,[^,]*,[^,]*,[^,]*,(.*)");

    private BlockRuns() {
    }

    static List<Measurement> read(List<Path> runDirectories) throws IOException {
        List<Measurement> measurements = new ArrayList<>();
        for (Path run : runDirectories) {
            measurements.addAll(read(run));
        }
        return measurements;
    }

    static List<Measurement> read(Path runDirectory) throws IOException {
        Experiment experiment = Experiment.ofRun(runDirectory.getFileName().toString());
        Path summary = runDirectory.resolve(SummaryStats.FILE_NAME);
        if (!Files.exists(summary)) {
            throw new IllegalArgumentException("Run " + runDirectory + " has no " + SummaryStats.FILE_NAME);
        }
        return Files.readAllLines(summary).stream()
                .skip(1)
                .map(ROW::matcher)
                .filter(Matcher::matches)
                .map(row -> Measurement.ofValue(Cell.of(experiment, row.group(2)), row.group(1), row.group(4).strip(),
                        Double.parseDouble(row.group(3))))
                .toList();
    }
}
