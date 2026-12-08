package org.ulpgc.tarantino.control.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.control.ports.Rebuilds;

/**
 * Step 7 of the reconciliation (SPEC §5.3), which the factory runs in design {@code grid} only: when a member marked the
 * current generation degraded and no rebuild runs, “Open a rebuild”, so the indexers read the documents again into the
 * next generation and “Switch generation” clears the mark (SPEC §11.3).
 */
public class RebuildDegradedIndexCommand {

    private static final Logger LOGGER = LoggerFactory.getLogger(RebuildDegradedIndexCommand.class);

    private final Rebuilds rebuilds;

    public RebuildDegradedIndexCommand(Rebuilds rebuilds) {
        this.rebuilds = rebuilds;
    }

    public void execute() {
        if (rebuilds.runningTarget().isPresent() || !rebuilds.currentDegraded()) {
            return;
        }
        LOGGER.info("Opened a rebuild into generation {} because the current one is degraded", rebuilds.open());
    }
}
