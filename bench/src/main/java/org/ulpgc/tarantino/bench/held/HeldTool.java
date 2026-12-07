package org.ulpgc.tarantino.bench.held;

import com.mongodb.client.MongoDatabase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.held.HeldWork.HeldWorker;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * {@code bench held <run dir> <operations url> <node>...} (SPEC §8.4, step 3): right before a fault, saves in
 * {@code held.json} what the workers of the nodes about to stop hold. The workers come from {@code GET /control/workers}
 * at the operations url, a gateway's port 8081, and their work from the MongoDB of {@code TARANTINO_MONGO_URI}. A node
 * with no worker in that listing, such as a mistyped name, fails the call instead of saving an empty {@code held.json}.
 */
public final class HeldTool {

    private static final Logger LOGGER = LoggerFactory.getLogger(HeldTool.class);
    private static final int DONE = 0;
    private static final int FAILED = 1;
    private static final int WRONG_USAGE = 2;
    private static final int FIRST_NODE = 2;
    private static final Duration CONTROL_TIMEOUT = Duration.ofSeconds(10);

    private HeldTool() {
    }

    public static int run(List<String> args) {
        if (args.size() <= FIRST_NODE) {
            LOGGER.error("Usage: bench held <run dir> <operations url> <node>...");
            return WRONG_USAGE;
        }
        TarantinoConfig config = TarantinoConfig.fromEnvironment(TarantinoService.CONTROL);
        try {
            HeldWork held = hold(new ControlWorkers(URI.create(args.get(1)), CONTROL_TIMEOUT),
                    MongoDatabases.database(config.mongoUri()), args.subList(FIRST_NODE, args.size()), Clock.systemUTC());
            Path file = held.writeTo(Path.of(args.getFirst()));
            LOGGER.info("{} workers of {} hold {} books and {} batches; saved in {}", held.workers().size(), held.nodes(),
                    held.books().size(), held.batches().size(), file);
            return DONE;
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Could not save the held work: {}", e.getMessage());
            return FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return FAILED;
        }
    }

    static HeldWork hold(ControlWorkers control, MongoDatabase database, List<String> nodes, Clock clock)
            throws IOException, InterruptedException {
        List<HeldWorker> workers = control.of(nodes);
        List<String> withoutWorkers = nodes.stream()
                .filter(node -> workers.stream().noneMatch(worker -> worker.node().equals(node)))
                .toList();
        if (!withoutWorkers.isEmpty()) {
            throw new IllegalArgumentException("control lists no worker on " + withoutWorkers);
        }
        List<String> workerIds = workers.stream().map(HeldWorker::workerId).toList();
        MongoHeldWork work = new MongoHeldWork(database);
        return new HeldWork(clock.instant(), List.copyOf(nodes), workers, work.downloading(workerIds), work.writing(workerIds));
    }
}
