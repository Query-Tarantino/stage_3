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

/** Runs a process with {@link ProcessBuilder}, its arguments as a list and its standard error merged (SPEC §14.2). */
public final class SystemProcessRunner implements ProcessRunner {

    public static final int TIMED_OUT = 124;

    @Override
    public int run(List<String> command, Path directory, Map<String, String> environment, Duration timeout, Consumer<String> lines) {
        try {
            ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true);
            builder.environment().putAll(environment);
            Process process = builder.start();
            process.getOutputStream().close();
            Thread reader = Thread.ofVirtual().start(() -> forward(process, lines));
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly().waitFor();
                reader.join();
                lines.accept("Timed out after " + timeout.toSeconds() + " s: " + String.join(" ", command));
                return TIMED_OUT;
            }
            reader.join();
            return process.exitValue();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while running " + command.getFirst(), e);
        }
    }

    private static void forward(Process process, Consumer<String> lines) {
        try (BufferedReader output = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            output.lines().forEach(lines);
        } catch (IOException e) {
            lines.accept("Could not read the output: " + e.getMessage());
        }
    }
}
