package org.ulpgc.tarantino.bench.integrity;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.bench.coordination.TransitionLine;
import org.ulpgc.tarantino.bench.held.HeldWork;
import org.ulpgc.tarantino.bench.integrity.WorkReport.HeldOutcome;
import org.ulpgc.tarantino.bench.integrity.WorkReport.MissingIndexUpdate;
import org.ulpgc.tarantino.bench.logs.WorkerTransition;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkCheckTest {

    private static final Instant HELD_AT = at("10:00:10");
    private static final Instant RECOVERED_AT = at("10:01:00");
    private static final String BATCH_A = "6716f0c2a1b2c3d4e5f60701";
    private static final String BATCH_B = "6716f0c2a1b2c3d4e5f60702";
    private static final String BATCH_C = "6716f0c2a1b2c3d4e5f60703";
    private static final String HELD_BATCH = "6716f0c2a1b2c3d4e5f60704";
    private static final String NEW_BATCH = "6716f0c2a1b2c3d4e5f60705";
    private static final Map<Integer, String> STATUSES = Map.of(1, "PUBLISHED", 2, "QUEUED", 3, "FAILED", 4, "INDEXING", 11, "DOWNLOADED");
    private static final Map<String, List<Integer>> BATCHES = Map.of(BATCH_A, List.of(1, 4), BATCH_C, List.of(1));
    private static final WorkReads READS = new WorkReads() {
        @Override
        public Map<Integer, String> statusesOf(Collection<Integer> bookIds) {
            return bookIds.stream().filter(STATUSES::containsKey).collect(Collectors.toMap(bookId -> bookId, STATUSES::get));
        }

        @Override
        public Map<String, List<Integer>> bookIdsOfBatches(int generation, Collection<String> batchIds) {
            return batchIds.stream().filter(BATCHES::containsKey).collect(Collectors.toMap(batchId -> batchId, BATCHES::get));
        }
    };
    private static final HeldWork HELD = new HeldWork(HELD_AT, List.of("n3"), List.of(),
            List.of(book(10), book(11), book(12)),
            List.of(new HeldWork.HeldBatch(HELD_BATCH, 1, "n3-w1", "claim-batch", HELD_AT, List.of(20, 21))));
    private static final List<WorkerTransition> LINES = List.of(
            line("book", "1", "DOWNLOADING", "DOWNLOADED", null, "10:00:05", "n1-w1"),
            line("book", "2", "DOWNLOADING", "DOWNLOADED", null, "10:00:06", "n1-w1"),
            line("batch", BATCH_A, "WRITING", "PUBLISHED", null, "10:00:07", "n2-w1"),
            line("batch", BATCH_B, "WRITING", "PUBLISHED", null, "10:00:08", "n2-w1"),
            line("batch", BATCH_C, "WRITING", "PUBLISHED", null, "10:00:09", "n2-w1"),
            line("book", "11", "DOWNLOADING", "DOWNLOADED", null, "10:00:12", "n3-w1"),
            line("book", "10", "QUEUED", "DOWNLOADING", null, "10:00:20", "n1-w1"),
            line("batch", HELD_BATCH, "WRITING", "ABANDONED", null, "10:00:30", "control-n1"),
            line("book", "21", "DOWNLOADED", "INDEXING", NEW_BATCH, "10:00:40", "n3-w1"),
            line("book", "3", "DOWNLOADING", "DOWNLOADED", null, "10:01:30", "n1-w1"));

    @Test
    void listsWhatWasAcknowledgedBeforeTheRecoveryAndIsNotInTheFinalState() {
        WorkReport work = new WorkCheck(LINES, READS).check(RECOVERED_AT, Optional.of(HELD), List.of(7), List.of("n2-w1"));

        assertEquals(List.of(2), work.missingDocuments());
        assertEquals(List.of(new MissingIndexUpdate(BATCH_A, 1, true, List.of(4)), new MissingIndexUpdate(BATCH_B, 1, false, List.of())),
                work.missingIndexUpdates());
        assertEquals(List.of(7), work.duplicated());
        assertEquals(List.of("n2-w1"), work.stale());
        assertTrue(work.dataLoss());
    }

    @Test
    void tellsHowEachPieceOfHeldWorkEnded() {
        WorkReport work = new WorkCheck(LINES, READS).check(RECOVERED_AT, Optional.of(HELD), List.of(), List.of());

        assertEquals(List.of(
                new HeldOutcome("book", "10", "n3-w1", WorkCheck.TAKEN_OVER, "n1-w1", at("10:00:20")),
                new HeldOutcome("book", "11", "n3-w1", WorkCheck.FINISHED_BY_OWNER, "n3-w1", at("10:00:12")),
                new HeldOutcome("book", "12", "n3-w1", WorkCheck.UNFINISHED, null, null),
                new HeldOutcome("batch", HELD_BATCH, "n3-w1", WorkCheck.RETRIED_BY_OWNER, "n3-w1", at("10:00:40"))), work.held());
    }

    @Test
    void checksEveryAcknowledgementOfARunThatNeverRecovered() {
        WorkReport work = new WorkCheck(LINES, READS).check(null, Optional.empty(), List.of(), List.of());

        assertEquals(List.of(2, 3), work.missingDocuments());
        assertEquals(List.of(), work.held());
    }

    private static HeldWork.HeldBook book(int bookId) {
        return new HeldWork.HeldBook(bookId, "n3-w1", "claim-" + bookId, HELD_AT);
    }

    private static WorkerTransition line(String entity, String id, String from, String to, String batchId, String time, String worker) {
        Integer generation = entity.equals(TransitionLine.BATCH) ? 1 : null;
        return new WorkerTransition(new TransitionLine(entity, id, from, to, batchId, generation, null, at(time)), worker,
                worker.substring(0, worker.indexOf('-')), at(time));
    }

    private static Instant at(String time) {
        return Instant.parse("2026-12-09T" + time + "Z");
    }
}
