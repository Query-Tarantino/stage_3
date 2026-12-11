package org.ulpgc.tarantino.bench.health;

import org.slf4j.Logger;
import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.function.Function;

/**
 * CLI entry point for {@code bench health <run dir>} (SPEC §8.4, §9 and §12.4).
 *
 * <p>Polls {@code TARANTINO_CONSUL} every 200 ms for {@code tarantino-query} health and writes rows to
 * {@code <run dir>/health.csv} until interrupted or terminated with {@code SIGTERM}.
 */
public final class HealthTool {

    static final String CONSUL_ENV = "TARANTINO_CONSUL";

    private static final Logger LOGGER = LoggerFactory.getLogger(HealthTool.class);
    private static final int DONE = 0;
    private static final int WRONG_USAGE = 2;
    private static final int FAILED = 1;

    private HealthTool() {
    }

    public static int run(List<String> args) {
        return run(args, System::getenv, HealthRecorder.DEFAULT_INTERVAL, new CountDownLatch(1), true);
    }

    /**
     * The same in a JVM that runs other tools, as the desktop service does (SPEC §14.2): the environment of its call, no
     * shutdown hook, and it stops once {@code stop} is counted down.
     */
    public static int runUntil(List<String> args, CountDownLatch stop) {
        return run(args, ToolEnvironment.current()::get, HealthRecorder.DEFAULT_INTERVAL, stop, false);
    }

    static int run(
            List<String> args,
            Function<String, String> env,
            Duration interval,
            CountDownLatch stopSignal,
            boolean registerShutdownHook) {
        if (args == null || args.size() != 1 || args.getFirst().isBlank()) {
            LOGGER.error("Usage: bench health <run dir>");
            return WRONG_USAGE;
        }
        String consulUrl = env.apply(CONSUL_ENV);
        if (consulUrl == null || consulUrl.isBlank()) {
            LOGGER.error("Environment variable {} is required for bench health", CONSUL_ENV);
            return WRONG_USAGE;
        }
        Path outputFile = Path.of(args.getFirst()).resolve(HealthCsvWriter.FILE_NAME);
        HttpConsulHealthClient client;
        try {
            client = new HttpConsulHealthClient(consulUrl);
        } catch (IllegalArgumentException invalidUrl) {
            LOGGER.error("Invalid {} URL '{}': {}", CONSUL_ENV, consulUrl, invalidUrl.getMessage());
            return WRONG_USAGE;
        }
        HealthCsvWriter writer;
        try {
            writer = new HealthCsvWriter(outputFile);
        } catch (IOException ioError) {
            client.close();
            LOGGER.error("Could not open {} for writing: {}", outputFile, ioError.getMessage());
            return FAILED;
        }
        HealthRecorder recorder = new HealthRecorder(
                client,
                ConsulHealthClient.DEFAULT_SERVICE,
                writer,
                Clock.systemUTC(),
                interval,
                HealthRecorder.DEFAULT_STOP_TIMEOUT);
        Thread shutdownHook = registerShutdownHook
                ? Thread.ofPlatform().name("bench-health-shutdown").unstarted(() -> {
                    stopSignal.countDown();
                    closeQuietly(recorder, client);
                    Runtime.getRuntime().halt(DONE);
                })
                : null;
        if (shutdownHook != null) {
            Runtime.getRuntime().addShutdownHook(shutdownHook);
        }
        try {
            recorder.start();
            stopSignal.await();
            return DONE;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return DONE;
        } finally {
            closeQuietly(recorder, client);
            removeShutdownHookQuietly(shutdownHook);
        }
    }

    private static void closeQuietly(HealthRecorder recorder, HttpConsulHealthClient client) {
        try {
            recorder.close();
        } catch (IOException closeError) {
            LOGGER.warn("Error closing health recorder: {}", closeError.getMessage());
        } finally {
            client.close();
        }
    }

    private static void removeShutdownHookQuietly(Thread shutdownHook) {
        if (shutdownHook == null) {
            return;
        }
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook);
        } catch (IllegalStateException ignoredDuringShutdown) {
            LOGGER.debug("JVM shutdown already in progress");
        }
    }
}
