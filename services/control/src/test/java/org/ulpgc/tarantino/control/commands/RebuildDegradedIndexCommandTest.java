package org.ulpgc.tarantino.control.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.control.ports.Rebuilds;

import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RebuildDegradedIndexCommandTest {

    @Test
    void opensARebuildOfTheNextGenerationWhenTheCurrentOneIsDegraded() {
        DegradableIndex index = new DegradableIndex(OptionalInt.empty(), true);

        new RebuildDegradedIndexCommand(index).execute();

        assertEquals(OptionalInt.of(2), index.running);
    }

    @Test
    void leavesARunningRebuildToRepairTheIndex() {
        DegradableIndex index = new DegradableIndex(OptionalInt.of(3), true);

        new RebuildDegradedIndexCommand(index).execute();

        assertEquals(OptionalInt.of(3), index.running);
        assertEquals(0, index.opened);
    }

    @Test
    void opensNothingWhileTheIndexIsWhole() {
        DegradableIndex index = new DegradableIndex(OptionalInt.empty(), false);

        new RebuildDegradedIndexCommand(index).execute();

        assertEquals(OptionalInt.empty(), index.running);
    }

    private static final class DegradableIndex implements Rebuilds {

        private static final int CURRENT = 1;

        private OptionalInt running;
        private final boolean degraded;
        private int opened;

        DegradableIndex(OptionalInt running, boolean degraded) {
            this.running = running;
            this.degraded = degraded;
        }

        @Override
        public OptionalInt runningTarget() {
            return running;
        }

        @Override
        public int currentGeneration() {
            return CURRENT;
        }

        @Override
        public boolean currentDegraded() {
            return degraded;
        }

        @Override
        public int open() {
            opened++;
            running = OptionalInt.of(running.orElse(CURRENT + 1));
            return running.getAsInt();
        }

        @Override
        public boolean readyToSwitch(int target) {
            return false;
        }

        @Override
        public boolean switchTo(int target) {
            return false;
        }

        @Override
        public boolean finish(int target) {
            return false;
        }
    }
}
