package org.ulpgc.tarantino.bench.figures;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.manifest.Manifest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

/**
 * {@code bench figures [<figures.csv>]} (SPEC §9): checks that every table and figure of the report that
 * {@code benchmarks/figures.csv} lists, with the columns {@code item}, {@code caption}, {@code run_id}, {@code file} and
 * {@code command}, names a run of {@code benchmarks/runs/}, a folder with its {@code manifest.json}, and, when it names a
 * file, a file of that run. It fails on
 * the first header that is not that one and lists every row it cannot find, so a figure never cites a run that is not in
 * the repository. CI runs it.
 */
public final class FiguresTool {

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;
    static final Path DEFAULT_FILE = Path.of("benchmarks", "figures.csv");
    static final String HEADER = "item,caption,run_id,file,command";

    private static final Logger LOGGER = LoggerFactory.getLogger(FiguresTool.class);
    private static final String RUNS = "runs";
    private static final int COLUMNS = 5;
    private static final int RUN_ID = 2;
    private static final int FILE = 3;

    private FiguresTool() {
    }

    public static int run(List<String> args) {
        if (args.size() > 1) {
            LOGGER.error("Usage: bench figures [<figures.csv>]");
            return WRONG_USAGE;
        }
        Path figures = args.isEmpty() ? DEFAULT_FILE : Path.of(args.getFirst());
        try {
            return check(figures);
        } catch (IOException unreadable) {
            LOGGER.error("Could not read {}: {}", figures, unreadable.getMessage());
            return FAILED;
        }
    }

    static int check(Path figures) throws IOException {
        if (!Files.isRegularFile(figures)) {
            LOGGER.error("{} does not exist", figures);
            return FAILED;
        }
        List<String> lines = Files.readAllLines(figures);
        if (lines.isEmpty() || !HEADER.equals(lines.getFirst())) {
            LOGGER.error("{} must start with the header {}", figures, HEADER);
            return FAILED;
        }
        Path runs = figures.toAbsolutePath().getParent().resolve(RUNS);
        List<String> problems = IntStream.range(1, lines.size())
                .filter(index -> !lines.get(index).isBlank())
                .mapToObj(index -> problem(runs, index + 1, lines.get(index)))
                .flatMap(Optional::stream)
                .toList();
        problems.forEach(LOGGER::error);
        if (problems.isEmpty()) {
            LOGGER.info("Every run and file of the {} figures of {} is in {}", lines.size() - 1, figures, runs);
            return DONE;
        }
        return FAILED;
    }

    private static Optional<String> problem(Path runs, int lineNumber, String line) {
        List<String> fields = fields(line);
        if (fields.size() != COLUMNS) {
            return Optional.of("Line " + lineNumber + " has " + fields.size() + " columns, not " + COLUMNS + ": " + line);
        }
        String runId = fields.get(RUN_ID);
        if (runId.isBlank() || !Files.isRegularFile(runs.resolve(runId).resolve(Manifest.FILE_NAME))) {
            return Optional.of("Line " + lineNumber + " names run " + runId + ", which is not in " + runs);
        }
        String file = fields.get(FILE);
        if (!file.isBlank() && !Files.exists(runs.resolve(runId).resolve(file))) {
            return Optional.of("Line " + lineNumber + " names " + file + ", which run " + runId + " does not have");
        }
        return Optional.empty();
    }

    static List<String> fields(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int index = 0; index < line.length(); index++) {
            char character = line.charAt(index);
            if (character == '"' && quoted && index + 1 < line.length() && line.charAt(index + 1) == '"') {
                field.append('"');
                index++;
            } else if (character == '"') {
                quoted = !quoted;
            } else if (character == ',' && !quoted) {
                fields.add(field.toString());
                field.setLength(0);
            } else {
                field.append(character);
            }
        }
        fields.add(field.toString());
        return fields;
    }
}
