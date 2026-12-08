package org.ulpgc.tarantino.bench.integrity;

import org.ulpgc.tarantino.bench.recovery.Pause;
import org.ulpgc.tarantino.common.model.WorkerAddress;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * The wait before the index check in design {@code grid} (SPEC §8.5): every member must report {@code cluster_safe}
 * and the {@code index_version} of {@code GET /index/status}, asked every second, before the published counts are
 * summed, or the check fails after {@code TARANTINO_PHASE_TIMEOUT_SECONDS}.
 */
final class GridSettlement {

    private static final Duration POLL = Duration.ofSeconds(1);

    private final HttpInstances instances;
    private final Clock clock;
    private final Pause pause;
    private final Duration timeout;

    GridSettlement(HttpInstances instances, Clock clock, Pause pause, Duration timeout) {
        this.instances = instances;
        this.clock = clock;
        this.pause = pause;
        this.timeout = timeout;
    }

    void await(List<WorkerAddress> members, String indexVersion) {
        Instant deadline = clock.instant().plus(timeout);
        List<String> unsettled = unsettled(members, indexVersion);
        while (!unsettled.isEmpty()) {
            if (!clock.instant().isBefore(deadline)) {
                throw new IllegalStateException("After " + timeout.toSeconds() + " s these members were still not cluster safe on "
                        + indexVersion + ": " + unsettled);
            }
            pause.sleep(POLL);
            unsettled = unsettled(members, indexVersion);
        }
    }

    private List<String> unsettled(List<WorkerAddress> members, String indexVersion) {
        return members.stream()
                .filter(member -> !instances.settled(member, indexVersion))
                .map(WorkerAddress::workerId)
                .toList();
    }
}
