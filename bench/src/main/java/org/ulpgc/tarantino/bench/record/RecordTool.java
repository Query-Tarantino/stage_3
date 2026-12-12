package org.ulpgc.tarantino.bench.record;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.network.SessionInventory;
import org.ulpgc.tarantino.bench.run.EnvFile;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

/**
 * {@code bench record <run dir>} (SPEC §9): from the operator machine, records the containers and the host of every
 * node of {@code cluster/inventory.env} until it is stopped or every stream ends. A script starts it in the background
 * and stops it when the measured phases end; on SIGTERM it ends its streams, lets every row be written and exits with
 * its own status.
 */
public final class RecordTool {

    /** The folder of a run where each node's samples go, as {@code nodes/<node>/}. */
    public static final String NODES = "nodes";

    private static final Logger LOGGER = LoggerFactory.getLogger(RecordTool.class);
    private static final int DONE = 0;
    private static final int FAILED = 1;
    private static final int WRONG_USAGE = 2;
    private static final String INTERFACE_PREFIX = "TARANTINO_INTERFACE_";
    private static final long STOP_SECONDS = 10;

    private RecordTool() {
    }

    public static int run(List<String> args) {
        ProcessLineStreams streams = new ProcessLineStreams();
        CompletableFuture<Integer> outcome = new CompletableFuture<>();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            streams.stopAll();
            Runtime.getRuntime().halt(outcome.completeOnTimeout(FAILED, STOP_SECONDS, TimeUnit.SECONDS).join());
        }));
        try {
            int status = run(args, SessionInventory.FILE, ToolEnvironment.current(), streams, Clock.systemUTC());
            outcome.complete(status);
            return status;
        } catch (RuntimeException failure) {
            outcome.complete(FAILED);
            LOGGER.error("Could not record the nodes: {}", failure.getMessage());
            return FAILED;
        }
    }

    static int run(List<String> args, Path inventoryFile, Map<String, String> environment, LineStreams streams, Clock clock) {
        if (args.size() != 1) {
            LOGGER.error("Usage: bench record <run dir>");
            return WRONG_USAGE;
        }
        Path runDirectory = Path.of(args.getFirst());
        Map<String, String> variables = EnvFile.read(inventoryFile);
        List<NodeRecorder> recorders = SessionInventory.read(inventoryFile, environment).nodes().stream()
                .map(node -> new NodeRecorder(node.name(), node.sshDestination(), networkInterface(variables, node.name()), runDirectory, streams, clock))
                .toList();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Long>> recordings = recorders.stream()
                    .flatMap(recorder -> Stream.<LongSupplier>of(recorder::recordContainers, recorder::recordHost))
                    .map(recording -> threads.submit(recording::getAsLong))
                    .toList();
            long failed = recordings.stream().filter(RecordTool::failed).count();
            LOGGER.info("Recorded {} nodes into {}; {} of {} streams failed", recorders.size(), runDirectory, failed, recordings.size());
            return failed == 0 ? DONE : FAILED;
        }
    }

    private static String networkInterface(Map<String, String> variables, String node) {
        return Optional.ofNullable(variables.get(INTERFACE_PREFIX + node))
                .filter(name -> !name.isBlank())
                .orElseThrow(() -> new IllegalArgumentException(SessionInventory.FILE + " has no " + INTERFACE_PREFIX + node));
    }

    private static boolean failed(Future<Long> recording) {
        try {
            recording.get();
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        } catch (ExecutionException e) {
            LOGGER.error("A recording stream failed: {}", e.getCause().getMessage());
            return true;
        }
    }
}
