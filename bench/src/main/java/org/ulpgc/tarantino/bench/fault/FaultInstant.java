package org.ulpgc.tarantino.bench.fault;

import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

/** The three instants of a fault run (SPEC §8.4), in the order they are reached. */
enum FaultInstant {

    FAILED(run -> true, FaultRun::failedAt, FaultRun::failed),
    RESTORED(run -> run.failedAt() != null, FaultRun::restoredAt, FaultRun::restored),
    RECOVERED(run -> run.restoredAt() != null, FaultRun::recoveredAt, FaultRun::recovered);

    private final Predicate<FaultRun> follows;
    private final Function<FaultRun, Instant> reached;
    private final BiFunction<FaultRun, Instant, FaultRun> reach;

    FaultInstant(Predicate<FaultRun> follows, Function<FaultRun, Instant> reached, BiFunction<FaultRun, Instant, FaultRun> reach) {
        this.follows = follows;
        this.reached = reached;
        this.reach = reach;
    }

    static Optional<FaultInstant> named(String name) {
        return Arrays.stream(values()).filter(instant -> instant.value().equals(name)).findFirst();
    }

    String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    boolean follows(FaultRun run) {
        return follows.test(run);
    }

    Optional<Instant> in(FaultRun run) {
        return Optional.ofNullable(reached.apply(run));
    }

    FaultRun reach(FaultRun run, Instant at) {
        return reach.apply(run, at);
    }
}
