package org.ulpgc.tarantino.control.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.control.model.Leadership;

import java.util.OptionalInt;
import java.util.function.BooleanSupplier;

/**
 * One pass of the leader on the thread {@code reconciliation} (SPEC §5.3): the seeding, once in each term it leads,
 * and then the reconciliation. A follower does nothing. The seeding starts only while this instance still holds the
 * lease by the server's clock, as each reconciliation step does, and one that fails or does not start is tried again
 * on the next pass.
 */
public class LeaderPassCommand {

    private static final Logger LOGGER = LoggerFactory.getLogger(LeaderPassCommand.class);
    private static final int NO_TERM = 0;

    private final Leadership leadership;
    private final BooleanSupplier leading;
    private final Runnable seed;
    private final ReconcileCommand reconcile;
    private int seededTerm = NO_TERM;

    public LeaderPassCommand(Leadership leadership, BooleanSupplier leading, Runnable seed, ReconcileCommand reconcile) {
        this.leadership = leadership;
        this.leading = leading;
        this.seed = seed;
        this.reconcile = reconcile;
    }

    public void execute() {
        OptionalInt term = leadership.term();
        if (term.isEmpty() || !seededIn(term.getAsInt())) {
            return;
        }
        reconcile.execute();
    }

    private boolean seededIn(int term) {
        if (term == seededTerm) {
            return true;
        }
        try {
            if (!leading.getAsBoolean()) {
                return false;
            }
            seed.run();
            seededTerm = term;
            return true;
        } catch (RuntimeException e) {
            LOGGER.warn("Seeding stopped, the next pass tries it again: {}", e.getMessage());
            return false;
        }
    }
}
