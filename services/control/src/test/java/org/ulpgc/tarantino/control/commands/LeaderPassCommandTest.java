package org.ulpgc.tarantino.control.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.control.model.Leadership;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

class LeaderPassCommandTest {

    private final List<String> done = new ArrayList<>();
    private final Leadership leadership = new Leadership();
    private final ReconcileCommand reconcile = new ReconcileCommand(List.of(() -> done.add("reconcile")), () -> true,
            Clock.systemUTC());

    @Test
    void aFollowerNeitherSeedsNorReconciles() {
        new LeaderPassCommand(leadership, () -> true, seed(), reconcile).execute();

        assertEquals(List.of(), done);
    }

    @Test
    void aNewLeaderSeedsOnceAndThenReconcilesOnEveryPass() {
        leadership.follow(OptionalInt.of(1));
        LeaderPassCommand pass = new LeaderPassCommand(leadership, () -> true, seed(), reconcile);

        pass.execute();
        pass.execute();

        assertEquals(List.of("seed", "reconcile", "reconcile"), done);
    }

    @Test
    void aLeaderSeedsAgainWhenItLeadsInANewTerm() {
        LeaderPassCommand pass = new LeaderPassCommand(leadership, () -> true, seed(), reconcile);

        leadership.follow(OptionalInt.of(1));
        pass.execute();
        leadership.follow(OptionalInt.of(2));
        pass.execute();

        assertEquals(List.of("seed", "reconcile", "seed", "reconcile"), done);
    }

    @Test
    void aSeedingThatFailsIsTriedAgainOnTheNextPassBeforeAnyReconciliation() {
        leadership.follow(OptionalInt.of(1));
        List<Runnable> seedings = new ArrayList<>(List.of(() -> {
            throw new IllegalStateException("MongoDB does not answer");
        }, () -> done.add("seed")));
        LeaderPassCommand pass = new LeaderPassCommand(leadership, () -> true, () -> seedings.removeFirst().run(), reconcile);

        pass.execute();
        pass.execute();

        assertEquals(List.of("seed", "reconcile"), done);
    }

    @Test
    void aLeaderWhoseLeaseExpiredSinceItsLastBeatDoesNotSeedUntilItHoldsTheLeaseAgain() {
        leadership.follow(OptionalInt.of(1));
        AtomicBoolean holdsTheLease = new AtomicBoolean(false);
        LeaderPassCommand pass = new LeaderPassCommand(leadership, holdsTheLease::get, seed(), reconcile);

        pass.execute();
        holdsTheLease.set(true);
        pass.execute();

        assertEquals(List.of("seed", "reconcile"), done);
    }

    @Test
    void aLeaseCheckThatFailsBeforeSeedingEndsThePassAndTheNextPassSeeds() {
        leadership.follow(OptionalInt.of(1));
        List<BooleanSupplier> leaseChecks = new ArrayList<>(List.of(() -> {
            throw new IllegalStateException("MongoDB does not answer");
        }, () -> true));
        LeaderPassCommand pass = new LeaderPassCommand(leadership, () -> leaseChecks.removeFirst().getAsBoolean(), seed(), reconcile);

        assertDoesNotThrow(pass::execute);
        pass.execute();

        assertEquals(List.of("seed", "reconcile"), done);
    }

    private Runnable seed() {
        return () -> done.add("seed");
    }
}
