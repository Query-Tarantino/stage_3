package org.ulpgc.tarantino.bench.fault;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Every alive worker is ready on the same index version, the one {@code GET /index/status} reports (SPEC §8.4, step 6).
 * A fault run keeps every role at its default, so these are the alive workers with the role {@code query}.
 */
record ReadyWorkers(OperationsApi operations) implements RecoveryCondition {

    @Override
    public Optional<String> unmetAt(Instant now) {
        String indexVersion = operations.indexVersion();
        List<OperationsApi.QueryWorker> workers = operations.aliveQueryWorkers();
        if (workers.isEmpty()) {
            return Optional.of("control lists no alive worker with the role query");
        }
        List<String> notReady = workers.stream()
                .filter(worker -> !operations.readyOn(worker).map(indexVersion::equals).orElse(false))
                .map(OperationsApi.QueryWorker::workerId)
                .toList();
        return notReady.isEmpty() ? Optional.empty() : Optional.of(notReady + " are not ready on " + indexVersion);
    }
}
