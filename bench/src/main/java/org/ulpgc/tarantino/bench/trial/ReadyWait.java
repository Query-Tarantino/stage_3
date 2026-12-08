package org.ulpgc.tarantino.bench.trial;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.recovery.Pause;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Step 3 of a trial of block {@code comparison} (SPEC §9): every alive worker with the role {@code query} is ready on
 * the index version of {@code GET /index/status} and, in design {@code grid}, the cluster is safe. It asks every 5 s,
 * and only reads the placement once every instance is ready, because in design {@code grid} each answer counts the
 * member's published entries.
 */
final class ReadyWait {

    static final Duration POLL = Duration.ofSeconds(5);

    private static final Logger LOGGER = LoggerFactory.getLogger(ReadyWait.class);

    private final ReadyCluster cluster;
    private final Clock clock;
    private final Pause pause;

    ReadyWait(ReadyCluster cluster, Clock clock, Pause pause) {
        this.cluster = cluster;
        this.clock = clock;
        this.pause = pause;
    }

    /** Whether the deployment was ready before {@code timeout} passed. */
    boolean readyWithin(Duration timeout) {
        Instant deadline = clock.instant().plus(timeout);
        Optional<String> unmet = unmet();
        while (unmet.isPresent()) {
            if (!clock.instant().plus(POLL).isBefore(deadline)) {
                LOGGER.error("Not ready after {} s: {}", timeout.toSeconds(), unmet.get());
                return false;
            }
            LOGGER.info("Not ready yet: {}", unmet.get());
            pause.sleep(POLL);
            unmet = unmet();
        }
        return true;
    }

    /** What still keeps the deployment from being ready, or empty once it is. */
    Optional<String> unmet() {
        Optional<String> indexVersion = cluster.indexVersion();
        if (indexVersion.isEmpty()) {
            return Optional.of("GET /index/status gave no index version");
        }
        List<TrialWorker> workers = cluster.workers();
        List<TrialWorker> queryWorkers = workers.stream().filter(TrialWorker::query).toList();
        if (queryWorkers.isEmpty()) {
            return Optional.of("control lists no alive worker with the role query");
        }
        List<String> notReady = queryWorkers.stream()
                .filter(worker -> !cluster.readyOn(worker).equals(indexVersion))
                .map(TrialWorker::workerId)
                .toList();
        if (!notReady.isEmpty()) {
            return Optional.of(notReady + " are not ready on " + indexVersion.get());
        }
        List<String> unsafe = workers.stream()
                .filter(worker -> !cluster.clusterSafe(worker))
                .map(TrialWorker::workerId)
                .toList();
        return unsafe.isEmpty() ? Optional.empty() : Optional.of(unsafe + " do not report a safe cluster");
    }
}
