package org.ulpgc.tarantino.bench.fault;

import org.ulpgc.tarantino.bench.recovery.HttpStack;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * The recovery condition of a lab fault run (SPEC §8.4, step 6) over the cluster behind {@code TARANTINO_OPERATIONAL_URL},
 * the MongoDB of {@code TARANTINO_MONGO_URI} and the tranches of {@code TARANTINO_WORKLOAD}, and the healthy baseline
 * of step 1 over the same cluster, each given up {@code TARANTINO_PHASE_TIMEOUT_SECONDS} after it starts waiting.
 */
record ClusterRecovery(Map<String, String> environment, Clock clock) implements Recovery, Baseline {

    static final String PHASE_TIMEOUT_SECONDS = "TARANTINO_PHASE_TIMEOUT_SECONDS";
    static final String DEFAULT_PHASE_TIMEOUT_SECONDS = "1800";

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(2);

    @Override
    public Optional<Instant> waitFrom(Path runDirectory, Instant restoredAt) {
        return poll(restoredAt, (config, operations) -> {
            Map<String, RecoveryCondition> conditions = new LinkedHashMap<>();
            conditions.put("tranches published", publishedTranches(config, PublishedTranches.BOTH_TRANCHES));
            conditions.put("workers ready", new ReadyWorkers(operations));
            conditions.put("documents replicated", new ReplicatedDocuments(operations));
            conditions.put("load quiet", new QuietLoad(runDirectory));
            return conditions;
        });
    }

    @Override
    public boolean reachedFrom(Instant start) {
        return poll(start, (config, operations) -> {
            Map<String, RecoveryCondition> conditions = new LinkedHashMap<>();
            conditions.put("tranche 1 published", publishedTranches(config, PublishedTranches.TRANCHE1));
            conditions.put("workers ready", new ReadyWorkers(operations));
            return conditions;
        }).isPresent();
    }

    private Optional<Instant> poll(Instant from, BiFunction<TarantinoConfig, OperationsApi, Map<String, RecoveryCondition>> conditions) {
        TarantinoConfig config = TarantinoConfig.from(environment, TarantinoService.CONTROL);
        URI operationsUrl = URI.create(environment.getOrDefault(HttpStack.OPERATIONAL_URL, HttpStack.DEFAULT_OPERATIONAL_URL));
        Duration phaseTimeout = Duration.ofSeconds(Long.parseLong(environment.getOrDefault(PHASE_TIMEOUT_SECONDS, DEFAULT_PHASE_TIMEOUT_SECONDS)));
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build()) {
            OperationsApi operations = new OperationsApi(operationsUrl, client, REQUEST_TIMEOUT);
            return new RecoveryWait(conditions.apply(config, operations), clock, Thread::sleep).until(from.plus(phaseTimeout));
        }
    }

    private static PublishedTranches publishedTranches(TarantinoConfig config, List<String> tranches) {
        return new PublishedTranches(MongoDatabases.database(config.mongoUri()), PublishedTranches.bookIdsOf(config.workload(), tranches));
    }
}
