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
import java.util.Map;
import java.util.Optional;

/**
 * The recovery condition of a lab fault run (SPEC §8.4, step 6) over the cluster behind {@code TARANTINO_OPERATIONAL_URL},
 * the MongoDB of {@code TARANTINO_MONGO_URI} and the tranches of {@code TARANTINO_WORKLOAD}, given up
 * {@code TARANTINO_PHASE_TIMEOUT_SECONDS} after {@code restored_at}.
 */
record ClusterRecovery(Map<String, String> environment, Clock clock) implements Recovery {

    static final String PHASE_TIMEOUT_SECONDS = "TARANTINO_PHASE_TIMEOUT_SECONDS";
    static final String DEFAULT_PHASE_TIMEOUT_SECONDS = "1800";

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(2);

    @Override
    public Optional<Instant> waitFrom(Path runDirectory, Instant restoredAt) {
        TarantinoConfig config = TarantinoConfig.from(environment, TarantinoService.CONTROL);
        URI operationsUrl = URI.create(environment.getOrDefault(HttpStack.OPERATIONAL_URL, HttpStack.DEFAULT_OPERATIONAL_URL));
        Duration phaseTimeout = Duration.ofSeconds(Long.parseLong(environment.getOrDefault(PHASE_TIMEOUT_SECONDS, DEFAULT_PHASE_TIMEOUT_SECONDS)));
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build()) {
            OperationsApi operations = new OperationsApi(operationsUrl, client, REQUEST_TIMEOUT);
            Map<String, RecoveryCondition> conditions = new LinkedHashMap<>();
            conditions.put("tranches published", new PublishedTranches(MongoDatabases.database(config.mongoUri()),
                    PublishedTranches.bookIdsOf(config.workload())));
            conditions.put("workers ready", new ReadyWorkers(operations));
            conditions.put("documents replicated", new ReplicatedDocuments(operations));
            conditions.put("load quiet", new QuietLoad(runDirectory));
            return new RecoveryWait(conditions, clock, Thread::sleep).until(restoredAt.plus(phaseTimeout));
        }
    }
}
