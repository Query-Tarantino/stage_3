package org.ulpgc.tarantino.bench.availability;


import org.ulpgc.tarantino.bench.logs.RunNodes;
import org.ulpgc.tarantino.bench.logs.NodeLogs;
import org.ulpgc.tarantino.bench.logs.WorkerTransition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.availability.PeriodFigures.Figure;
import org.ulpgc.tarantino.bench.fault.FaultRun;
import org.ulpgc.tarantino.bench.held.HeldWork;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorkFiguresTest {

    private static final Instant FAILED_AT = Instant.parse("2026-12-09T10:00:10Z");
    private static final Instant RESTORED_AT = Instant.parse("2026-12-09T10:00:20Z");
    private static final FaultRun FAULT = new FaultRun("F1-one-node", "local", "W4", List.of("n3"), "stop", true, FAILED_AT, RESTORED_AT, null);
    private static final HeldWork HELD = new HeldWork(FAILED_AT, List.of("n3"), List.of(),
            List.of(new HeldWork.HeldBook(1342, "n3-w1", "claim-1", FAILED_AT)),
            List.of(new HeldWork.HeldBatch("batch-7", 1, "n3-w1", "claim-2", FAILED_AT, List.of(11, 12))));

    @TempDir
    Path run;

    @Test
    void timesTheTakeoverOfHeldWorkAndTheReturnOfTheRestoredWorker() throws IOException {
        writeLog("n3", List.of(
                line("book", "1342", "QUEUED", "DOWNLOADING", "10:00:05", "n3-w1", "n3"),
                line("book", "99", "QUEUED", "DOWNLOADING", "10:00:23", "n3-w1", "n3")));
        writeLog("n1", List.of(
                line("book", "1342", "DOWNLOADING", "QUEUED", "10:00:25", "control-n1", "n1"),
                line("batch", "batch-7", "WRITING", "ABANDONED", "10:00:26", "control-n1", "n1"),
                line("book", "1342", "QUEUED", "DOWNLOADING", "10:00:27", "n1-w1", "n1")));
        writeLog("n2", List.of(line("book", "12", "QUEUED", "INDEXING", "10:00:28", "n2-w1", "n2")));

        Map<String, Figure> figures = figures(Optional.of(HELD));

        assertEquals(Map.of(WorkFigures.TAKEOVER_SECONDS, 17.0, WorkFigures.BOOKS_RETRIED, 1.0,
                        WorkFigures.BATCHES_ABANDONED, 1.0, WorkFigures.REJOIN_WORK_SECONDS, 3.0),
                values(figures));
    }

    @Test
    void reportsOnlyTheReturnWithoutHeldWork() throws IOException {
        writeLog("n3", List.of(line("batch", "batch-9", "-", "WRITING", "10:00:21.500", "n3-w1", "n3")));

        assertEquals(Map.of(WorkFigures.REJOIN_WORK_SECONDS, 1.5), values(figures(Optional.empty())));
    }

    private Map<String, Figure> figures(Optional<HeldWork> held) {
        return new WorkFigures(WorkerTransition.of(NodeLogs.lines(run), RunNodes.of(run)), FAULT).of(held);
    }

    private static Map<String, Double> values(Map<String, Figure> figures) {
        return figures.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().value()));
    }

    private void writeLog(String node, List<String> lines) throws IOException {
        Files.write(Files.createDirectories(run.resolve("logs").resolve(node)).resolve("worker.log"), lines);
    }

    private static String line(String entity, String id, String from, String to, String time, String worker, String node) {
        String at = "2026-12-09T" + time + "Z";
        return "worker-1  | " + at + " [pool-2] INFO TransitionLog - transition entity=" + entity + " id=" + id + " from=" + from
                + " to=" + to + " batch_id=- generation=- enqueued_at=- at=" + at + " worker=" + worker + " node=" + node;
    }
}
