package org.ulpgc.tarantino.control.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.LeaderLog;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LeaderPassCommandTest {

    private final List<String> done = new ArrayList<>();
    private final ReconcileCommand reconcile = new ReconcileCommand(List.of(() -> done.add("reconcile")), () -> true,
            Clock.systemUTC());

    @Test
    void aFollowerNeitherSeedsNorReconciles() {
        LeadershipCommand leadership = leadership(new ScriptedLeaderLease().follows());
        leadership.execute();

        new LeaderPassCommand(leadership, seed(), reconcile).execute();

        assertEquals(List.of(), done);
    }

    @Test
    void aNewLeaderSeedsOnceAndThenReconcilesOnEveryPass() {
        LeadershipCommand leadership = leadership(new ScriptedLeaderLease().leads(1));
        leadership.execute();
        LeaderPassCommand pass = new LeaderPassCommand(leadership, seed(), reconcile);

        pass.execute();
        pass.execute();

        assertEquals(List.of("seed", "reconcile", "reconcile"), done);
    }

    @Test
    void aLeaderSeedsAgainWhenItLeadsInANewTerm() {
        LeadershipCommand leadership = leadership(new ScriptedLeaderLease().leads(1).leads(2));
        LeaderPassCommand pass = new LeaderPassCommand(leadership, seed(), reconcile);

        leadership.execute();
        pass.execute();
        leadership.execute();
        pass.execute();

        assertEquals(List.of("seed", "reconcile", "seed", "reconcile"), done);
    }

    @Test
    void aSeedingThatFailsIsTriedAgainOnTheNextPassBeforeAnyReconciliation() {
        LeadershipCommand leadership = leadership(new ScriptedLeaderLease().leads(1));
        leadership.execute();
        List<Runnable> seedings = new ArrayList<>(List.of(() -> {
            throw new IllegalStateException("MongoDB does not answer");
        }, () -> done.add("seed")));
        LeaderPassCommand pass = new LeaderPassCommand(leadership, () -> seedings.removeFirst().run(), reconcile);

        pass.execute();
        pass.execute();

        assertEquals(List.of("seed", "reconcile"), done);
    }

    private Runnable seed() {
        return () -> done.add("seed");
    }

    private static LeadershipCommand leadership(ScriptedLeaderLease lease) {
        return new LeadershipCommand(lease, new LeaderLog(new WorkerIdentity("control-n1", "n1")), () -> {
        });
    }
}
