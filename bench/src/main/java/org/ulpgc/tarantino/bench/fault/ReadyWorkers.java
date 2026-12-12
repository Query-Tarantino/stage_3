package org.ulpgc.tarantino.bench.fault;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Every alive worker with the role {@code query} is ready on the same index version, the one {@code GET /index/status}
 * reports (SPEC §8.4, steps 1 and 6).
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
