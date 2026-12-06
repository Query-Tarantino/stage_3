package org.ulpgc.tarantino.bench.comparison;

import org.ulpgc.tarantino.bench.manifest.Manifest;
import org.ulpgc.tarantino.bench.manifest.Trial;
import org.ulpgc.tarantino.bench.stats.SummaryStats;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Reads the runs of block {@code comparison}. {@code all.sh} runs each script with {@code --repetition <n>}, so each
 * run holds one repetition of each of its configurations and the mean of a {@code summary.csv} row is that repetition's
 * value (SPEC §9). Its trials are the folders of {@code logs/<trial>/} and the trials its manifest records. A run with
 * two repetitions of one configuration, a trial passed twice in two runs, a row it cannot read, or runs from more than
 * one commit, which no block may mix, fail instead of being counted.
 */
final class BlockRuns {

    private static final Pattern ROW = Pattern.compile("([^,]+),\"([^\"]*)\",([^,]+),[^,]*,[^,]*,[^,]*,[^,]*,[^,]*,(.*)");
    private static final Pattern TRIAL = Pattern.compile("(.+)-rep-([1-9]\\d*)");
    private static final String LOGS = "logs";
    private static final int METRIC = 1;
    private static final int CONFIGURATION = 2;
    private static final int MEAN = 3;
    private static final int UNIT = 4;

    private BlockRuns() {
    }

    static List<Measurement> read(List<Path> runDirectories) throws IOException {
        requireEachTrialOnce(runDirectories);
        List<Measurement> measurements = new ArrayList<>();
        for (Path run : runDirectories) {
            measurements.addAll(read(run));
        }
        return measurements;
    }

    /** The one commit every run of the block came from. */
    static String commit(List<Path> runDirectories) {
        Set<String> commits = runDirectories.stream().map(run -> Manifest.readFrom(run).git().commit()).collect(Collectors.toSet());
        if (commits.size() != 1) {
            throw new IllegalArgumentException("The runs come from the commits " + commits + "; a block runs from one");
        }
        return commits.iterator().next();
    }

    private static List<Measurement> read(Path runDirectory) throws IOException {
        Experiment experiment = Experiment.ofRun(runDirectory.getFileName().toString());
        requireOneRepetition(runDirectory);
        Path summary = runDirectory.resolve(SummaryStats.FILE_NAME);
        if (!Files.exists(summary)) {
            throw new IllegalArgumentException("Run " + runDirectory + " has no " + SummaryStats.FILE_NAME);
        }
        return Files.readAllLines(summary).stream().skip(1).map(line -> measurement(experiment, runDirectory, line)).toList();
    }

    private static Measurement measurement(Experiment experiment, Path runDirectory, String line) {
        Matcher row = ROW.matcher(line);
        if (!row.matches()) {
            throw new IllegalArgumentException("Unreadable row of " + runDirectory.resolve(SummaryStats.FILE_NAME) + ": " + line);
        }
        return Measurement.ofValue(Cell.of(experiment, row.group(CONFIGURATION)), row.group(METRIC), row.group(UNIT).strip(),
                Double.parseDouble(row.group(MEAN)));
    }

    /** The trials of a run: its {@code logs/<trial>/} folders and the trials its manifest records. */
    static Set<String> trials(Path runDirectory) throws IOException {
        Set<String> trials = new TreeSet<>();
        Manifest.readFrom(runDirectory).trials().stream().map(Trial::name).forEach(trials::add);
        Path logs = runDirectory.resolve(LOGS);
        if (Files.isDirectory(logs)) {
            try (Stream<Path> folders = Files.list(logs)) {
                folders.filter(Files::isDirectory).map(folder -> folder.getFileName().toString())
                        .filter(trial -> TRIAL.matcher(trial).matches()).forEach(trials::add);
            }
        }
        return trials;
    }

    private static void requireEachTrialOnce(List<Path> runDirectories) throws IOException {
        Map<String, List<Path>> runsByTrial = new HashMap<>();
        for (Path run : runDirectories) {
            for (String trial : trials(run)) {
                runsByTrial.computeIfAbsent(Experiment.ofRun(run.getFileName().toString()).experimentName() + "/" + trial,
                        key -> new ArrayList<>()).add(run);
            }
        }
        runsByTrial.forEach((trial, runs) -> {
            if (runs.size() > 1) {
                throw new IllegalArgumentException("Trial " + trial + " is in " + runs + "; pass one run of each repetition");
            }
        });
    }

    private static void requireOneRepetition(Path runDirectory) throws IOException {
        Set<String> trials = trials(runDirectory);
        if (trials.isEmpty()) {
            throw new IllegalArgumentException("Run " + runDirectory + " has no trials in logs/ or in its manifest");
        }
        Map<String, Set<String>> repetitions = trials.stream().map(TRIAL::matcher).filter(Matcher::matches)
                .collect(Collectors.groupingBy(trial -> trial.group(1), Collectors.mapping(trial -> trial.group(2), Collectors.toSet())));
        repetitions.forEach((configuration, numbers) -> {
            if (numbers.size() > 1) {
                throw new IllegalArgumentException("Run " + runDirectory + " holds repetitions " + numbers + " of " + configuration
                        + "; bench comparison reads runs of one repetition, as all.sh makes them");
            }
        });
    }
}
