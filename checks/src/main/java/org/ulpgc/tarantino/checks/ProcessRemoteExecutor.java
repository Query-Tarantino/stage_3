package org.ulpgc.tarantino.checks;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * {@link RemoteExecutor} backed by {@link ProcessBuilder} that drains stdout and stderr concurrently to avoid pipe
 * deadlocks and forcibly terminates processes that exceed their timeout.
 */
final class ProcessRemoteExecutor implements RemoteExecutor {

    private static final Duration DRAIN_GRACE = Duration.ofSeconds(2);

    @Override
    public CommandResult execute(List<String> command, Duration timeout) throws IOException, InterruptedException {
        if (command == null || command.isEmpty()) {
            throw new IllegalArgumentException("command must not be empty");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        Process process = new ProcessBuilder(command).start();
        CompletableFuture<String> stdoutFuture = readAsync(process.getInputStream());
        CompletableFuture<String> stderrFuture = readAsync(process.getErrorStream());
        try {
            boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(DRAIN_GRACE.toMillis(), TimeUnit.MILLISECONDS);
                throw new IOException("Remote command timed out after " + timeout.toSeconds() + "s");
            }
            return new CommandResult(process.exitValue(), joinOutput(stdoutFuture), joinOutput(stderrFuture));
        } catch (InterruptedException interrupted) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw interrupted;
        }
    }

    private static CompletableFuture<String> readAsync(InputStream stream) {
        return CompletableFuture.supplyAsync(() -> {
            try (InputStream input = stream) {
                return new String(input.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException exception) {
                return "";
            }
        }, runnable -> Thread.ofVirtual().start(runnable));
    }

    private static String joinOutput(CompletableFuture<String> future) throws IOException, InterruptedException {
        try {
            return future.get(DRAIN_GRACE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException exception) {
            throw new IOException("Failed to read process output", exception.getCause());
        } catch (java.util.concurrent.TimeoutException exception) {
            future.cancel(true);
            return "";
        }
    }
}
