package org.ulpgc.tarantino.control.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.control.ports.LeaderLease;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReconcileCommandTest {

    private static final Instant NOW = Instant.parse("2026-10-21T10:06:30Z");

    private final List<String> stepsRun = new ArrayList<>();

    @Test
    void runsTheStepsInOrderAndRecordsThatThePassFinished() {
        ReconcileCommand reconcile = new ReconcileCommand(List.of(step("downloads"), step("batches"), step("books")),
                new PassLease(() -> true));

        reconcile.execute();

        assertEquals(List.of("downloads", "batches", "books"), stepsRun);
        assertEquals(Optional.of(NOW), reconcile.lastReconciliation());
    }

    @Test
    void aFailingStepStopsThePassWithoutThrowingOrRecordingIt() {
        ReconcileCommand reconcile = new ReconcileCommand(List.of(step("downloads"), mongoDown(), step("books")),
                new PassLease(() -> true));

        reconcile.execute();

        assertEquals(List.of("downloads"), stepsRun);
        assertEquals(Optional.empty(), reconcile.lastReconciliation());
    }

    @Test
    void theNextPassStartsOverFromTheFirstStep() {
        ReconcileCommand reconcile = new ReconcileCommand(List.of(step("downloads"), mongoDown()), new PassLease(() -> true));

        reconcile.execute();
        reconcile.execute();

        assertEquals(List.of("downloads", "downloads"), stepsRun);
    }

    @Test
    void aLeaderThatLosesItsLeaseBetweenTwoStepsStopsBeforeTheNextOne() {
        Iterator<Boolean> leaseAlive = List.of(true, true, false).iterator();
        ReconcileCommand reconcile = new ReconcileCommand(List.of(step("downloads"), step("batches"), step("books")),
                new PassLease(leaseAlive::next));

        reconcile.execute();

        assertEquals(List.of("downloads", "batches"), stepsRun);
        assertEquals(Optional.empty(), reconcile.lastReconciliation());
    }

    @Test
    void aFollowerRunsNoStep() {
        ReconcileCommand reconcile = new ReconcileCommand(List.of(step("downloads"), step("batches")), new PassLease(() -> false));

        reconcile.execute();

        assertEquals(List.of(), stepsRun);
    }

    @Test
    void aLeaseThatCannotBeCheckedEndsThePassWithoutThrowing() {
        ReconcileCommand reconcile = new ReconcileCommand(List.of(step("downloads")), new PassLease(() -> {
            throw new IllegalStateException("MongoDB does not answer");
        }));

        reconcile.execute();

        assertEquals(List.of(), stepsRun);
    }

    private Runnable step(String name) {
        return () -> stepsRun.add(name);
    }

    private static Runnable mongoDown() {
        return () -> {
            throw new IllegalStateException("MongoDB does not answer");
        };
    }

    /** A lease held while {@code held} says so, which records a whole pass at {@link #NOW}. */
    private static final class PassLease implements LeaderLease {

        private final BooleanSupplier held;
        private Instant recorded;

        PassLease(BooleanSupplier held) {
            this.held = held;
        }

        @Override
        public void create() {
        }

        @Override
        public OptionalInt takeOrRenew() {
            return OptionalInt.empty();
        }

        @Override
        public boolean held() {
            return held.getAsBoolean();
        }

        @Override
        public boolean recordReconciliation() {
            recorded = NOW;
            return true;
        }

        @Override
        public Optional<Instant> lastReconciliation() {
            return Optional.ofNullable(recorded);
        }
    }
}
