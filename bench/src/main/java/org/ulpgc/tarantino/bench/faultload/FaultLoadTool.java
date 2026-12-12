package org.ulpgc.tarantino.bench.faultload;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.function.IntSupplier;

/**
 * CLI entry point for {@code bench fault-load <run dir> <public url>} (SPEC §8.4, §9 and PR #61).
 *
 * <p>Runs {@link OpenLoopLoadGenerator} until {@code SIGTERM} (or explicit shutdown signal), flushing every completed
 * request live to {@code <run dir>/load/fault-load.csv}. On shutdown, stops scheduling new ticks, cancels pending and
 * in-flight requests cleanly, waits up to {@code shutdownTimeout} for all planned ticks {@code 1..N} to emit their
 * rows, compresses atomically into {@code <run dir>/load/fault-load.csv.gz}, and deletes the uncompressed CSV only
 * after compression completes without sequence gaps.</p>
 */
public final class FaultLoadTool {

    public static final int DONE = 0;
    public static final int FAILED = 1;
    public static final int WRONG_USAGE = 2;

    public static final String ENV_WORKLOAD = "TARANTINO_WORKLOAD";
    public static final String DEFAULT_WORKLOAD = "workload";

    private static final Logger LOGGER = LoggerFactory.getLogger(FaultLoadTool.class);
    private static final String DISABLE_RETRY_CONNECT = "jdk.httpclient.disableRetryConnect";
    private static final String USAGE = "Usage: bench fault-load <run dir> <public url>";

    private FaultLoadTool() {
    }

    /** Executes {@code bench fault-load <run dir> <public url>} using system environment and a JVM shutdown hook. */
    public static int run(List<String> args) {
        System.setProperty(DISABLE_RETRY_CONNECT, Boolean.TRUE.toString());
        CountDownLatch stopSignal = new CountDownLatch(1);
        return run(args, ToolEnvironment.current(), Clock.systemUTC(), null, RuntimeHookRegistrar.JVM, stopSignal);
    }

    /**
     * The same in a JVM that runs other tools, as the desktop service does (SPEC §14.2): the environment of its call, no
     * shutdown hook, and it stops cleanly once {@code stop} is counted down. That JVM sets
     * {@code jdk.httpclient.disableRetryConnect} before its first request, since the JDK reads it only once.
     */
    public static int runUntil(List<String> args, CountDownLatch stop) {
        return run(args, ToolEnvironment.current(), Clock.systemUTC(), null, shutdownAction -> () -> {
        }, stop);
    }

    static int run(
            List<String> args,
            Map<String, String> environment,
            Clock clock,
            FaultLoadClient clientOverride,
            HookRegistrar hookRegistrar,
            CountDownLatch stopSignal) {
        if (args == null || args.size() != 2 || args.get(0).isBlank() || args.get(1).isBlank()) {
            LOGGER.error(USAGE);
            return WRONG_USAGE;
        }
        Objects.requireNonNull(environment, "environment must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        Objects.requireNonNull(hookRegistrar, "hookRegistrar must not be null");
        Objects.requireNonNull(stopSignal, "stopSignal must not be null");

        Path runDirectory = Path.of(args.get(0));
        String publicUrl = args.get(1);
        String workloadDir = environment.getOrDefault(ENV_WORKLOAD, DEFAULT_WORKLOAD);
        FaultLoadPaths paths = FaultLoadPaths.fromWorkloadDirectory(Path.of(workloadDir));

        FaultLoadRuntimeConfig runtimeConfig;
        try {
            runtimeConfig = FaultLoadRuntimeConfig.builder(paths)
                    .withEnvironment(environment)
                    .gatewayBaseUrl(publicUrl)
                    .build();
        } catch (IllegalArgumentException invalid) {
            LOGGER.error("Invalid fault-load configuration: {}", invalid.getMessage());
            return FAILED;
        }

        FaultLoadCsvWriter writer;
        OpenLoopLoadGenerator generator;
        try {
            writer = FaultLoadCsvWriter.openInRunDirectory(runDirectory);
        } catch (IOException failure) {
            LOGGER.error("Could not open live fault-load CSV in {}: {}", runDirectory, failure.getMessage());
            return FAILED;
        }

        try {
            generator = clientOverride != null
                    ? runtimeConfig.createGenerator(clientOverride, writer, clock)
                    : runtimeConfig.createGenerator(writer, clock);
        } catch (IOException | RuntimeException failure) {
            writer.abort();
            LOGGER.error("Could not initialize fault-load generator: {}", failure.getMessage());
            return FAILED;
        }

        IntSupplier shutdownAction = () -> {
            try {
                OpenLoopLoadGenerator.RunSummary summary = generator.cancel();
                LOGGER.info(
                        "Fault-load stopped cleanly: scheduled={}, completed={}, http_errors={}, timeouts={}, "
                                + "connection_errors={}, saturated={}, cancelled={}, incorrect_probes={}",
                        summary.scheduledCount(),
                        summary.completedCount(),
                        summary.httpErrorCount(),
                        summary.timeoutCount(),
                        summary.connectionErrorCount(),
                        summary.saturatedCount(),
                        summary.cancelledCount(),
                        summary.incorrectProbeCount());
            } catch (RuntimeException failure) {
                LOGGER.error("Fault-load shutdown encountered an error: {}", failure.getMessage());
            } finally {
                stopSignal.countDown();
            }
            return writer.isAborted() ? FAILED : DONE;
        };

        AutoCloseable hookHandle = hookRegistrar.register(shutdownAction);
        try {
            generator.start();
            LOGGER.info("Started open-loop fault-load against {} at {} req/s into {}",
                    runtimeConfig.gatewayBaseUrl(),
                    runtimeConfig.loadConfig().ratePerSecond(),
                    writer.liveFile());
            stopSignal.await();
            generator.cancel();
            return writer.isAborted() ? FAILED : DONE;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            generator.cancel();
            return writer.isAborted() ? FAILED : DONE;
        } catch (RuntimeException failure) {
            LOGGER.error("Fault-load execution failed: {}", failure.getMessage());
            writer.abort();
            generator.cancel();
            return FAILED;
        } finally {
            try {
                hookHandle.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** Hook registration seam enabling deterministic SIGTERM simulation in unit tests. */
    interface HookRegistrar {

        AutoCloseable register(IntSupplier shutdownAction);
    }

    private enum RuntimeHookRegistrar implements HookRegistrar {
        JVM;

        @Override
        public AutoCloseable register(IntSupplier shutdownAction) {
            Thread hook = new Thread(() -> Runtime.getRuntime().halt(shutdownAction.getAsInt()), "fault-load-shutdown");
            Runtime.getRuntime().addShutdownHook(hook);
            return () -> {
                try {
                    Runtime.getRuntime().removeShutdownHook(hook);
                } catch (IllegalStateException ignored) {
                }
            };
        }
    }
}
