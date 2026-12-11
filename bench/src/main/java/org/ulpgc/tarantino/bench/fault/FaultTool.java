package org.ulpgc.tarantino.bench.fault;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * {@code bench fault <run dir> start <scenario> <design> <configuration> <failure kind> <within tolerance> <node>…}
 * and {@code bench fault <run dir> failed|restored|recovered} (SPEC §9): writes {@code fault.json} at step 1 of a fault
 * run, then each instant of §8.4 once, in order, so a result is never overwritten. {@code recovered} polls the declared
 * recovery condition and writes the first instant it held, or leaves {@code recovered_at} {@code null} and fails.
 * {@code baseline} waits for the healthy baseline of step 1 and writes nothing.
 */
public final class FaultTool {

    private static final Logger LOGGER = LoggerFactory.getLogger(FaultTool.class);
    private static final int DONE = 0;
    private static final int REFUSED = 1;
    private static final int NOT_RECOVERED = 1;
    private static final int NO_BASELINE = 1;
    private static final int WRONG_USAGE = 2;
    private static final String START = "start";
    private static final String BASELINE = "baseline";
    private static final int START_ARGUMENTS = 8;
    private static final int INSTANT_ARGUMENTS = 2;
    private static final Set<String> DESIGNS = Set.of("local", "grid");
    private static final Set<String> FAILURE_KINDS = Set.of("stop", "pause", FaultRun.PROCESS);
    private static final Map<String, Boolean> TOLERANCES = Map.of("yes", true, "no", false);
    private static final String USAGE = "Usage: bench fault <run dir> start <scenario> <local|grid> <configuration> <stop|pause|process> <yes|no> <node>..."
            + " | bench fault <run dir> baseline|failed|restored|recovered";

    private FaultTool() {
    }

    public static int run(List<String> args) {
        Clock clock = Clock.systemUTC();
        ClusterRecovery cluster = new ClusterRecovery(ToolEnvironment.current(), clock);
        return run(args, clock, cluster, cluster);
    }

    static int run(List<String> args, Clock clock, Recovery recovery, Baseline baseline) {
        if (args.size() < INSTANT_ARGUMENTS) {
            return wrongUsage();
        }
        Path runDirectory = Path.of(args.getFirst());
        String command = args.get(1);
        if (command.equals(START)) {
            return start(runDirectory, args);
        }
        if (command.equals(BASELINE) && args.size() == INSTANT_ARGUMENTS) {
            return waitForBaseline(runDirectory, clock, baseline);
        }
        Optional<FaultInstant> instant = FaultInstant.named(command);
        if (args.size() != INSTANT_ARGUMENTS || instant.isEmpty()) {
            return wrongUsage();
        }
        return reach(runDirectory, instant.get(), clock, recovery);
    }

    private static int start(Path runDirectory, List<String> args) {
        if (args.size() < START_ARGUMENTS || !DESIGNS.contains(args.get(3)) || !FAILURE_KINDS.contains(args.get(5))
                || !TOLERANCES.containsKey(args.get(6))) {
            return wrongUsage();
        }
        if (Files.exists(runDirectory.resolve(FaultRun.FILE_NAME))) {
            LOGGER.error("{} already has {}", runDirectory, FaultRun.FILE_NAME);
            return REFUSED;
        }
        FaultRun.started(args.get(2), args.get(3), args.get(4), args.subList(START_ARGUMENTS - 1, args.size()), args.get(5),
                TOLERANCES.get(args.get(6))).writeTo(runDirectory);
        LOGGER.info("Started {} in {}", FaultRun.FILE_NAME, runDirectory);
        return DONE;
    }

    private static int waitForBaseline(Path runDirectory, Clock clock, Baseline baseline) {
        FaultRun.read(runDirectory);
        if (!baseline.reachedFrom(clock.instant())) {
            LOGGER.error("{} never reached its healthy baseline: the run stops here and does not count", runDirectory);
            return NO_BASELINE;
        }
        LOGGER.info("{} reached its healthy baseline", runDirectory);
        return DONE;
    }

    private static int reach(Path runDirectory, FaultInstant instant, Clock clock, Recovery recovery) {
        FaultRun run = FaultRun.read(runDirectory);
        Optional<Instant> earlier = instant.in(run);
        if (earlier.isPresent()) {
            LOGGER.error("{} of {} is already {}", instant.value(), runDirectory, earlier.get());
            return REFUSED;
        }
        if (!instant.follows(run)) {
            LOGGER.error("{} of {} comes after an instant it does not have yet", instant.value(), runDirectory);
            return REFUSED;
        }
        Optional<Instant> reachedAt = instant == FaultInstant.RECOVERED
                ? recovery.waitFrom(runDirectory, run.restoredAt())
                : Optional.of(clock.instant());
        if (reachedAt.isEmpty()) {
            LOGGER.error("{} never reached its recovery condition: recovered_at stays null", runDirectory);
            return NOT_RECOVERED;
        }
        instant.reach(run, reachedAt.get()).writeTo(runDirectory);
        LOGGER.info("{} at {}", instant.value(), reachedAt.get());
        return DONE;
    }

    private static int wrongUsage() {
        LOGGER.error(USAGE);
        return WRONG_USAGE;
    }
}
