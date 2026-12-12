package org.ulpgc.tarantino.checks;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

/** Executes an external process (such as {@code ssh}) with an explicit timeout, capturing stdout, stderr and exit code. */
@FunctionalInterface
interface RemoteExecutor {

    CommandResult execute(List<String> command, Duration timeout) throws IOException, InterruptedException;

    record CommandResult(int exitCode, String stdout, String stderr) {
    }
}
