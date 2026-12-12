package org.ulpgc.tarantino.bench.fault;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

/**
 * The load had no failed or timed-out request for 30 s (SPEC §8.4, step 6), read from {@code load/fault-load.csv} over
 * the 30 s of {@code scheduled_at} that end at the last request of its run of {@code sequence} from 1 without a gap:
 * every request planned up to there has ended, however late the generator sent it. The load must cover the whole
 * window and have sent something in it.
 */
record QuietLoad(Path runDirectory) implements RecoveryCondition {

    static final Duration WINDOW = Duration.ofSeconds(30);

    private static final long FIRST_SEQUENCE = 1;

    @Override
    public Optional<String> unmetAt(Instant now) {
        List<LoadRequest> ended = endedWithoutGap(FaultLoadFile.readLive(runDirectory));
        if (ended.isEmpty()) {
            return Optional.of("the load has no ended request yet");
        }
        Instant end = ended.getLast().scheduledAt();
        Instant start = end.minus(WINDOW);
        if (ended.getFirst().scheduledAt().isAfter(start)) {
            return Optional.of("the load does not cover " + start + " to " + end + " yet");
        }
        List<LoadRequest> window = ended.stream().filter(request -> !request.scheduledAt().isBefore(start)).toList();
        if (window.stream().noneMatch(LoadRequest::sent)) {
            return Optional.of("the load sent nothing from " + start + " to " + end);
        }
        long failures = window.stream().filter(request -> request.failed() || request.timedOut()).count();
        return failures == 0 ? Optional.empty() : Optional.of(failures + " failed or timed-out requests from " + start + " to " + end);
    }

    private static List<LoadRequest> endedWithoutGap(List<LoadRequest> bySequence) {
        long withoutGap = IntStream.range(0, bySequence.size())
                .takeWhile(index -> bySequence.get(index).sequence() == FIRST_SEQUENCE + index)
                .count();
        return bySequence.subList(0, (int) withoutGap);
    }
}
