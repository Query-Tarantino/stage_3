package org.ulpgc.tarantino.query.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.query.ports.PartitionLosses;
import org.ulpgc.tarantino.query.ports.PublishedBatches;
import org.ulpgc.tarantino.query.ports.PublishedBatches.CurrentIndexState;

/**
 * “Mark the index degraded” from every worker of design {@code grid}, with or without the role {@code query}, once its
 * member lost a partition of the current generation, retried on every beat until the pointer is marked (SPEC §5.1 and
 * §11.3). Losses of earlier generations are forgotten.
 */
public class ReportPartitionLossCommand {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReportPartitionLossCommand.class);

    private final PartitionLosses losses;
    private final PublishedBatches batches;

    public ReportPartitionLossCommand(PartitionLosses losses, PublishedBatches batches) {
        this.losses = losses;
        this.batches = batches;
    }

    /** If the member or MongoDB do not answer, it logs it without throwing, so the next beat tries again. */
    public void execute() {
        try {
            report();
        } catch (RuntimeException unavailable) {
            LOGGER.warn("Could not report a grid partition loss, the next beat tries again: {}", unavailable.getMessage());
        }
    }

    private void report() {
        if (!losses.any()) {
            return;
        }
        CurrentIndexState current = batches.currentState();
        losses.forgetBefore(current.generation());
        if (!current.degraded() && losses.lost(current.generation())) {
            batches.markDegraded(current.generation());
        }
    }
}
