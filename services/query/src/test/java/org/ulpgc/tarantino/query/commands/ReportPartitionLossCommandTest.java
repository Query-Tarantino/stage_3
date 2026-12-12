package org.ulpgc.tarantino.query.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.query.ports.PartitionLosses;
import org.ulpgc.tarantino.query.ports.PublishedBatches;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportPartitionLossCommandTest {

    private final Losses losses = new Losses();
    private final Pointer pointer = new Pointer();
    private final ReportPartitionLossCommand report = new ReportPartitionLossCommand(losses, pointer);

    @Test
    void marksTheCurrentGenerationDegradedOnceItsMemberLostAPartitionOfIt() {
        losses.record(2);
        pointer.generation = 2;

        report.execute();

        assertEquals(List.of(2), pointer.marked);
    }

    @Test
    void readsNothingFromMongoWhileTheMemberLostNothing() {
        pointer.failing = true;

        report.execute();

        assertEquals(0, pointer.reads);
    }

    @Test
    void forgetsALossOfAnEarlierGenerationWithoutMarkingTheCurrentOne() {
        losses.record(1);
        pointer.generation = 2;

        report.execute();

        assertEquals(List.of(), pointer.marked);
        assertFalse(losses.any());
    }

    @Test
    void leavesAPointerAlreadyMarkedAsItIs() {
        losses.record(2);
        pointer.generation = 2;
        pointer.degraded = true;

        report.execute();

        assertEquals(List.of(), pointer.marked);
    }

    @Test
    void keepsTheLossForTheNextBeatWhenMongoDoesNotAnswer() {
        losses.record(2);
        pointer.generation = 2;
        pointer.failing = true;

        report.execute();
        pointer.failing = false;
        report.execute();

        assertTrue(losses.lost(2));
        assertEquals(List.of(2), pointer.marked);
    }

    private static final class Losses implements PartitionLosses {

        private final Set<Integer> generations = new HashSet<>();

        void record(int generation) {
            generations.add(generation);
        }

        @Override
        public boolean any() {
            return !generations.isEmpty();
        }

        @Override
        public boolean lost(int generation) {
            return generations.contains(generation);
        }

        @Override
        public void forgetBefore(int currentGeneration) {
            generations.removeIf(generation -> generation < currentGeneration);
        }
    }

    private static final class Pointer implements PublishedBatches {

        private final List<Integer> marked = new ArrayList<>();
        private int generation = 1;
        private boolean degraded;
        private boolean failing;
        private int reads;

        @Override
        public int currentGeneration() {
            return currentState().generation();
        }

        @Override
        public CurrentIndexState currentState() {
            reads++;
            if (failing) {
                throw new IllegalStateException("MongoDB does not answer");
            }
            return new CurrentIndexState(generation, degraded);
        }

        @Override
        public boolean markDegraded(int degradedGeneration) {
            marked.add(degradedGeneration);
            degraded = true;
            return true;
        }

        @Override
        public List<String> publishedBatchIds(int batchGeneration) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, List<Integer>> bookIds(int batchGeneration, Collection<String> batchIds) {
            throw new UnsupportedOperationException();
        }
    }
}
