package org.ulpgc.tarantino.control.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.control.ports.GenerationMaps;
import org.ulpgc.tarantino.control.ports.OldGenerations;

/**
 * Step 6.3 of the reconciliation (SPEC §5.3): drops the generations below the current one after the grace period. It
 * destroys a generation's maps before its collections, because the collections are how the next pass finds it again.
 */
public class DropOldGenerationsCommand {

    private static final Logger LOGGER = LoggerFactory.getLogger(DropOldGenerationsCommand.class);

    private final OldGenerations generations;
    private final GenerationMaps maps;

    public DropOldGenerationsCommand(OldGenerations generations, GenerationMaps maps) {
        this.generations = generations;
        this.maps = maps;
    }

    public void execute() {
        generations.settledCurrent().ifPresent(this::dropBefore);
    }

    private void dropBefore(int current) {
        generations.existingBefore(current).forEach(this::drop);
    }

    private void drop(int generation) {
        maps.destroy(generation);
        generations.drop(generation);
        LOGGER.info("Dropped generation {}", generation);
    }
}
