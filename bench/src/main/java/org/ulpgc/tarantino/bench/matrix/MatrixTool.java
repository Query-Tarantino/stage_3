package org.ulpgc.tarantino.bench.matrix;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** {@code bench matrix <run dir>} (SPEC §13.4): writes {@code matrix.csv} from the run's logs and exits 1 if a cell is empty. */
public final class MatrixTool {

    static final String FILE_NAME = "matrix.csv";

    private static final Logger LOGGER = LoggerFactory.getLogger(MatrixTool.class);
    private static final int FULL = 0;
    private static final int EMPTY_CELL = 1;
    private static final int WRONG_USAGE = 2;
    private static final String LINE_END = "\n";

    private MatrixTool() {
    }

    public static int run(List<String> args) {
        if (args.size() != 1) {
            LOGGER.error("Usage: bench matrix <run dir>");
            return WRONG_USAGE;
        }
        Path runDirectory = Path.of(args.getFirst());
        List<MatrixRow> rows = new NodeTaskMatrix(RunLogs.of(runDirectory)).rows();
        write(runDirectory.resolve(FILE_NAME), rows);
        List<String> empty = rows.stream().filter(MatrixRow::isEmpty).map(row -> row.workerId() + " " + row.task().value()).toList();
        if (rows.isEmpty() || !empty.isEmpty()) {
            LOGGER.error("The matrix of {} has empty cells: {}", runDirectory, rows.isEmpty() ? "no role lines" : empty);
            return EMPTY_CELL;
        }
        LOGGER.info("Every worker performed every task; {} rows in {}", rows.size(), runDirectory.resolve(FILE_NAME));
        return FULL;
    }

    private static void write(Path file, List<MatrixRow> rows) {
        try {
            Files.writeString(file, Stream.concat(Stream.of(MatrixRow.HEADER), rows.stream().map(MatrixRow::csv))
                    .map(line -> line + LINE_END).collect(Collectors.joining()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
