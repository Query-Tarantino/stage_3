package org.ulpgc.tarantino.bench.fault;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.recovery.HttpStack;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code bench placement <run dir> <moment> [<trial>]}: saves {@code GET /internal/placement?gc=true} of every alive
 * worker {@code control} lists as {@code placement/[<trial>/]<worker>-<moment>.json} (SPEC §6.8 and §9), the
 * {@code baseline} and {@code recovered} of a fault run (§8.4) or the {@code empty} and {@code loaded} of a trial.
 */
public final class PlacementTool {

    static final int DONE = 0;
    static final int NOT_EVERY_WORKER = 1;
    static final int WRONG_USAGE = 2;
    static final Set<String> MOMENTS = Set.of("baseline", "recovered", "empty", "loaded");

    private static final Logger LOGGER = LoggerFactory.getLogger(PlacementTool.class);
    private static final Path PLACEMENT = Path.of("placement");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
    private static final int WITHOUT_TRIAL = 2;
    private static final int WITH_TRIAL = 3;
    private static final String JSON = ".json";

    private PlacementTool() {
    }

    public static int run(List<String> args) {
        return run(args, ToolEnvironment.current());
    }

    static int run(List<String> args, Map<String, String> environment) {
        if ((args.size() != WITHOUT_TRIAL && args.size() != WITH_TRIAL) || !MOMENTS.contains(args.get(1))) {
            LOGGER.error("Usage: bench placement <run dir> <{}> [<trial>]", String.join("|", MOMENTS));
            return WRONG_USAGE;
        }
        Path directory = args.size() == WITH_TRIAL ? Path.of(args.getFirst()).resolve(PLACEMENT).resolve(args.get(2))
                : Path.of(args.getFirst()).resolve(PLACEMENT);
        URI operationsUrl = URI.create(environment.getOrDefault(HttpStack.OPERATIONAL_URL, HttpStack.DEFAULT_OPERATIONAL_URL));
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build()) {
            OperationsApi operations = new OperationsApi(operationsUrl, client, REQUEST_TIMEOUT);
            List<OperationsApi.QueryWorker> workers = operations.aliveWorkers();
            long saved = workers.stream().filter(worker -> saved(operations, worker, directory, args.get(1))).count();
            LOGGER.info("Saved the placement of {} of {} alive workers in {}", saved, workers.size(), directory);
            return saved == workers.size() && !workers.isEmpty() ? DONE : NOT_EVERY_WORKER;
        }
    }

    private static boolean saved(OperationsApi operations, OperationsApi.QueryWorker worker, Path directory, String moment) {
        try {
            Files.createDirectories(directory);
            Files.writeString(directory.resolve(worker.workerId() + "-" + moment + JSON),
                    TarantinoJson.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(operations.placement(worker)));
            return true;
        } catch (IOException | UncheckedIOException e) {
            LOGGER.error("Could not save the placement of {}: {}", worker.workerId(), e.getMessage());
            return false;
        }
    }
}
