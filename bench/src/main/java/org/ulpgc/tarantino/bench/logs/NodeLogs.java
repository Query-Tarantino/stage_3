package org.ulpgc.tarantino.bench.logs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.coordination.TransitionLogs;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** The lines of every {@code logs/<node>/<process>.log} of a run without trials (SPEC §9). */
public final class NodeLogs {

    private static final Logger LOGGER = LoggerFactory.getLogger(NodeLogs.class);
    private static final String LOG_SUFFIX = ".log";
    private static final int NODE_AND_PROCESS_DEPTH = 2;

    private NodeLogs() {
    }

    public static List<String> lines(Path runDirectory) {
        Path logs = runDirectory.resolve(TransitionLogs.FOLDER);
        if (!Files.isDirectory(logs)) {
            LOGGER.warn("{} has no {}: no figure or event from the process logs", runDirectory, TransitionLogs.FOLDER);
            return List.of();
        }
        try (Stream<Path> files = Files.walk(logs, NODE_AND_PROCESS_DEPTH)) {
            return files.filter(file -> logs.relativize(file).getNameCount() == NODE_AND_PROCESS_DEPTH)
                    .filter(file -> file.getFileName().toString().endsWith(LOG_SUFFIX))
                    .sorted()
                    .flatMap(NodeLogs::linesOf)
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Stream<String> linesOf(Path log) {
        try {
            return Files.readAllLines(log).stream();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
