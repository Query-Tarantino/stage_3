package org.ulpgc.tarantino.control.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Supplier;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * The reconciliation of SPEC §5.3: its steps in their order, each idempotent, so any pass can resume from Mongo. Before
 * each step the leader checks that its lease is still alive, and stops the pass if it is not.
 */
public class ReconcileCommand {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReconcileCommand.class);

    private final List<Runnable> steps;
    private final BooleanSupplier leading;
    private final Runnable completed;
    private final Supplier<Optional<Instant>> lastReconciliation;

    public ReconcileCommand(List<Runnable> steps, BooleanSupplier leading, Clock clock) {
        this(steps, leading, clock, new AtomicReference<>());
    }

    private ReconcileCommand(List<Runnable> steps, BooleanSupplier leading, Clock clock, AtomicReference<Instant> local) {
        this(steps, leading, () -> local.set(clock.instant()), () -> Optional.ofNullable(local.get()));
    }

    public ReconcileCommand(List<Runnable> steps, BooleanSupplier leading, Runnable completed,
                            Supplier<Optional<Instant>> lastReconciliation) {
        this.steps = List.copyOf(steps);
        this.leading = leading;
        this.completed = completed;
        this.lastReconciliation = lastReconciliation;
    }

    /**
     * Runs every step in order while this instance leads. If one fails, as when Mongo or the broker do not answer, it
     * logs it and ends the pass there without throwing, so the scheduled loop keeps running.
     */
    public void execute() {
        try {
            if (runEveryStepWhileLeading()) {
                completed.run();
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Reconciliation stopped, the next pass starts over: {}", e.getMessage());
        }
    }

    private boolean runEveryStepWhileLeading() {
        for (Runnable step : steps) {
            if (!leading.getAsBoolean()) {
                LOGGER.info("Reconciliation stopped: this instance no longer holds the leader lease");
                return false;
            }
            step.run();
        }
        return true;
    }

    /** When the last whole pass finished, as {@code GET /control/status} returns it (SPEC §6.5). */
    public Optional<Instant> lastReconciliation() {
        return lastReconciliation.get();
    }
}
