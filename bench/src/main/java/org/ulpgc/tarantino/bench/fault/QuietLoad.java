package org.ulpgc.tarantino.bench.fault;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The load had no failed or timed-out request for 30 s (SPEC §8.4, step 6), read from {@code load/fault-load.csv} over
 * the 30 s of {@code scheduled_at} that end one client timeout before {@code now}, so every request of that window has
 * ended. The load must cover the whole window and have sent something in it.
 */
record QuietLoad(Path runDirectory) implements RecoveryCondition {

    static final Duration WINDOW = Duration.ofSeconds(30);
    static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(2);

    @Override
    public Optional<String> unmetAt(Instant now) {
        Instant end = now.minus(CLIENT_TIMEOUT);
        Instant start = end.minus(WINDOW);
        List<LoadRequest> requests = FaultLoadFile.readLive(runDirectory);
        if (requests.isEmpty() || requests.getFirst().scheduledAt().isAfter(start)) {
            return Optional.of("the load does not cover " + start + " to " + end + " yet");
        }
        List<LoadRequest> window = requests.stream()
                .filter(request -> !request.scheduledAt().isBefore(start) && request.scheduledAt().isBefore(end))
                .toList();
        if (window.stream().noneMatch(LoadRequest::sent)) {
            return Optional.of("the load sent nothing from " + start + " to " + end);
        }
        long failures = window.stream().filter(request -> request.failed() || request.timedOut()).count();
        return failures == 0 ? Optional.empty() : Optional.of(failures + " failed or timed-out requests from " + start + " to " + end);
    }
}
