package org.ulpgc.tarantino.devops.core.adapters;

import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Runs a process with {@link ProcessBuilder}, its arguments as a list and its standard error merged (SPEC §14.2). A
 * timeout or an interrupt of the calling thread kills it with every process it started.
 */
public final class SystemProcessRunner implements ProcessRunner {

    public static final int TIMED_OUT = 124;

    @Override
    public int run(List<String> command, Path directory, Map<String, String> environment, Duration timeout, Consumer<String> lines) {
        Process process = start(command, directory, environment);
        try {
            Thread reader = Thread.ofVirtual().start(() -> forward(process, lines));
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                destroy(process);
                reader.join();
                lines.accept("Timed out after " + timeout.toSeconds() + " s: " + String.join(" ", command));
                return TIMED_OUT;
            }
            reader.join();
            return process.exitValue();
        } catch (InterruptedException e) {
            destroy(process);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while running " + command.getFirst(), e);
        }
    }

    private static Process start(List<String> command, Path directory, Map<String, String> environment) {
        try {
            ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true);
            builder.environment().putAll(environment);
            Process process = builder.start();
            process.getOutputStream().close();
            return process;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void destroy(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly().onExit().join();
    }

    private static void forward(Process process, Consumer<String> lines) {
        try (BufferedReader output = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            output.lines().forEach(lines);
        } catch (IOException e) {
            lines.accept("Could not read the output: " + e.getMessage());
        }
    }
}
