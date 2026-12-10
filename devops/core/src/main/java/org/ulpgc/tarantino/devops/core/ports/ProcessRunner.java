package org.ulpgc.tarantino.devops.core.ports;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Runs a process with its arguments as a list, never through a shell (SPEC §14.2). */
public interface ProcessRunner {

    /** Its exit code; every line it prints, standard error included, goes to {@code lines}. */
    default int run(List<String> command, Path directory, Duration timeout, Consumer<String> lines) {
        return run(command, directory, Map.of(), timeout, lines);
    }

    /** The same, with these variables added to the environment it inherits. */
    int run(List<String> command, Path directory, Map<String, String> environment, Duration timeout, Consumer<String> lines);
}
