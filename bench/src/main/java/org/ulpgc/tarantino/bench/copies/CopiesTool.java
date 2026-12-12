package org.ulpgc.tarantino.bench.copies;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.recovery.HttpStack;
import org.ulpgc.tarantino.bench.run.TrialName;
import org.ulpgc.tarantino.bench.stats.SummaryStats;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * {@code bench copies <run dir> <trial>}: adds what the data copies cost in one trial of block {@code comparison} to the
 * run's {@code summary.csv} (SPEC §9), under the trial's configuration, from the {@code empty} and {@code loaded}
 * placement of every worker: {@code index_memory} and {@code index_backup_memory} in MiB per worker, and
 * {@code document_bytes} in MiB per node, which every worker of a node reports alike (SPEC §6.8); and, in design
 * {@code local}, {@code index_store}, the {@code index_size_mb} of {@code GET /index/status} at
 * {@code TARANTINO_OPERATIONAL_URL}, which every member of the replica set stores, so it runs while the trial is still
 * deployed.
 */
public final class CopiesTool {

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;
    static final String INDEX_MEMORY = "index_memory";
    static final String INDEX_BACKUP_MEMORY = "index_backup_memory";
    static final String DOCUMENT_BYTES = "document_bytes";
    static final String INDEX_STORE = "index_store";
    static final String MEBIBYTES = "MiB";

    private static final Logger LOGGER = LoggerFactory.getLogger(CopiesTool.class);
    private static final int ARGUMENTS = 2;
    private static final String PLACEMENT = "placement";
    private static final String EMPTY_SUFFIX = "-empty.json";
    private static final String LOADED_SUFFIX = "-loaded.json";
    private static final double BYTES_PER_MEBIBYTE = 1024.0 * 1024.0;
    private static final String WORKER_ID = "worker_id";
    private static final String NODE = "node";
    private static final String HEAP_USED_MB = "heap_used_mb";
    private static final String GRID = "grid";
    private static final String BACKUP_COST_MB = "backup_cost_mb";
    private static final String DOCUMENT_BYTES_FIELD = "document_bytes";

    private CopiesTool() {
    }

    public static int run(List<String> args) {
        if (args.size() != ARGUMENTS || !TrialName.isValid(args.get(1))) {
            LOGGER.error("Usage: bench copies <run dir> <trial>");
            return WRONG_USAGE;
        }
        return run(Path.of(args.getFirst()), args.get(1), new HttpIndexStore(HttpStack.operationalUrl(ToolEnvironment.current())));
    }

    static int run(Path runDirectory, String trial, IndexStore indexStore) {
        try {
            List<WorkerPlacement> workers = read(runDirectory.resolve(PLACEMENT).resolve(trial));
            if (workers.isEmpty()) {
                LOGGER.error("Trial {} has no worker with both its empty and loaded placement", trial);
                return FAILED;
            }
            OptionalDouble stored = indexStore.mebibytes();
            Path summary = runDirectory.resolve(SummaryStats.FILE_NAME);
            String configuration = TrialName.configuration(trial);
            append(summary, INDEX_MEMORY, configuration, values(workers, WorkerPlacement::indexMemoryMb));
            append(summary, INDEX_BACKUP_MEMORY, configuration, values(workers, WorkerPlacement::backupCostMb));
            append(summary, DOCUMENT_BYTES, configuration, documentMebibytesPerNode(workers));
            if (stored.isPresent()) {
                append(summary, INDEX_STORE, configuration, List.of(stored.getAsDouble()));
            }
            LOGGER.info("Trial {}: the copies of {} workers", trial, workers.size());
            return DONE;
        } catch (IOException | UncheckedIOException | IllegalArgumentException | IllegalStateException failure) {
            LOGGER.error("Could not add the cost of the copies of trial {}: {}", trial, failure.getMessage());
            return FAILED;
        }
    }

    static List<WorkerPlacement> read(Path trialPlacement) throws IOException {
        if (!Files.isDirectory(trialPlacement)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(trialPlacement)) {
            return files.map(file -> file.getFileName().toString())
                    .filter(name -> name.endsWith(LOADED_SUFFIX))
                    .map(name -> name.substring(0, name.length() - LOADED_SUFFIX.length()))
                    .sorted()
                    .map(worker -> worker(trialPlacement, worker))
                    .flatMap(Optional::stream)
                    .toList();
        }
    }

    private static Optional<WorkerPlacement> worker(Path trialPlacement, String worker) {
        Path empty = trialPlacement.resolve(worker + EMPTY_SUFFIX);
        if (!Files.isRegularFile(empty)) {
            return Optional.empty();
        }
        JsonNode before = json(empty);
        JsonNode loaded = json(trialPlacement.resolve(worker + LOADED_SUFFIX));
        return Optional.of(new WorkerPlacement(loaded.path(WORKER_ID).asText(worker), loaded.path(NODE).asText(),
                before.path(HEAP_USED_MB).asDouble(), loaded.path(HEAP_USED_MB).asDouble(),
                loaded.path(GRID).path(BACKUP_COST_MB).asDouble(0), loaded.path(DOCUMENT_BYTES_FIELD).asLong()));
    }

    private static List<Double> documentMebibytesPerNode(List<WorkerPlacement> workers) {
        Collection<Long> bytesByNode = workers.stream()
                .collect(Collectors.toMap(WorkerPlacement::node, WorkerPlacement::documentBytes, (first, second) -> first))
                .values();
        return bytesByNode.stream().map(bytes -> bytes / BYTES_PER_MEBIBYTE).toList();
    }

    private static List<Double> values(List<WorkerPlacement> workers, ToDoubleFunction<WorkerPlacement> measure) {
        return workers.stream().map(measure::applyAsDouble).toList();
    }

    private static void append(Path summary, String metric, String configuration, List<Double> values) throws IOException {
        SummaryStats.appendToSummary(summary, metric, configuration, SummaryStats.calculate(values), MEBIBYTES);
    }

    private static JsonNode json(Path file) {
        try {
            return TarantinoJson.mapper().readTree(file.toFile());
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }
}
