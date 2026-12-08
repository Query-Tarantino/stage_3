package org.ulpgc.tarantino.bench.matrix;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** The §4.8 lines of every process log of a run, {@code logs/<node>/<process>.log} (SPEC §9), each with its file and line. */
final class RunLogs {

    private static final String FOLDER = "logs";
    private static final String LOG = ".log";

    private RunLogs() {
    }

    static List<LogLine> of(Path runDirectory) {
        Path logs = runDirectory.resolve(FOLDER);
        try (Stream<Path> files = Files.walk(logs)) {
            return files.filter(file -> file.getFileName().toString().endsWith(LOG))
                    .sorted()
                    .flatMap(file -> lines(runDirectory, file))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Stream<LogLine> lines(Path runDirectory, Path file) {
        String name = runDirectory.relativize(file).toString().replace(File.separator, "/");
        List<String> texts = read(file);
        return IntStream.range(0, texts.size())
                .mapToObj(index -> LogLine.parse(texts.get(index), name, index + 1))
                .flatMap(Optional::stream);
    }

    private static List<String> read(Path file) {
        try {
            return Files.readAllLines(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
