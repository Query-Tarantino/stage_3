package org.ulpgc.tarantino.bench.matrix;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatrixToolTest {

    private static final Instant START = Instant.parse("2026-12-09T10:00:00Z");
    private static final List<String> ROTATION = List.of("crawler", "indexer", "query", "");
    private static final int WORKERS = 4;
    private static final int STEP_ONE_ASSIGNMENT = 1;
    private static final long ROUND_SECONDS = 100;

    @TempDir
    Path run;

    @Test
    void findsEveryWorkerPerformingEveryTaskInItsRound() throws IOException {
        writeRotation(true);

        assertEquals(0, MatrixTool.run(List.of(run.toString())));

        List<String> matrix = Files.readAllLines(run.resolve(MatrixTool.FILE_NAME));
        assertEquals(1 + WORKERS * MatrixTask.values().length, matrix.size());
        assertEquals(MatrixRow.HEADER, matrix.getFirst());
        assertTrue(matrix.contains("n1,n1-w1,ingestion,0,2,1,1000,2026-12-09T10:00:10Z,logs/n1/worker.log,3"), String.join("\n", matrix));
        assertTrue(matrix.contains("n2,n2-w1,ingestion,3,5,1,2003,2026-12-09T10:05:10Z,logs/n2/worker.log,10"), String.join("\n", matrix));
        assertTrue(matrix.contains("n4,n4-w1,search,3,5,1,request-4-3,2026-12-09T10:05:10Z,logs/n4/worker.log,10"), String.join("\n", matrix));
    }

    @Test
    void failsWhenAWorkerNeverPerformedATask() throws IOException {
        writeRotation(false);

        assertEquals(1, MatrixTool.run(List.of(run.toString())));

        assertTrue(Files.readAllLines(run.resolve(MatrixTool.FILE_NAME)).contains("n3,n3-w1,search,0,2,0,,,,"));
    }

    private void writeRotation(boolean n3Searches) throws IOException {
        for (int worker = 1; worker <= WORKERS; worker++) {
            Path log = Files.createDirectories(run.resolve("logs/n" + worker)).resolve("worker.log");
            Files.write(log, linesOf(worker, n3Searches || worker != 3));
        }
    }

    private static List<String> linesOf(int worker, boolean searches) {
        List<String> lines = new ArrayList<>();
        lines.add(role(worker, "crawler", "STOPPING", STEP_ONE_ASSIGNMENT, START.minusSeconds(ROUND_SECONDS)));
        for (int round = 0; round < ROTATION.size(); round++) {
            String role = ROTATION.get((worker - 1 + round) % ROTATION.size());
            Instant roundStart = START.plusSeconds(round * ROUND_SECONDS);
            int assignment = STEP_ONE_ASSIGNMENT + 1 + round;
            if (role.isEmpty()) {
                lines.add(log(worker, "transition entity=book id=9" + worker + " from=DOWNLOADING to=DOWNLOADED batch_id=- generation=- enqueued_at=- at=" + roundStart.plusSeconds(10)));
                continue;
            }
            lines.add(role(worker, role, "ACTIVE", assignment, roundStart.plusSeconds(1)));
            if (searches || !role.equals("query")) {
                lines.add(work(worker, role, round, roundStart.plusSeconds(10)));
            }
            lines.add(role(worker, role, "STOPPING", assignment + 1, roundStart.plusSeconds(95)));
        }
        return lines;
    }

    private static String work(int worker, String role, int round, Instant at) {
        return log(worker, switch (role) {
            case "crawler" -> "transition entity=book id=" + (1000 * worker + round) + " from=DOWNLOADING to=DOWNLOADED batch_id=- generation=- enqueued_at=- at=" + at;
            case "indexer" -> "transition entity=batch id=batch-" + worker + "-" + round + " from=WRITING to=PUBLISHED batch_id=- generation=1 enqueued_at=- at=" + at;
            default -> "task name=local-postings request_id=request-" + worker + "-" + round + " term=love postings=3 took_us=41 at=" + at;
        });
    }

    private static String role(int worker, String name, String to, int assignment, Instant at) {
        return log(worker, "role name=" + name + " from=STARTING to=" + to + " assignment=" + assignment + " at=" + at);
    }

    private static String log(int worker, String message) {
        return "worker-" + worker + "  | 2026-12-09T10:00:00.000000000Z [main] INFO org.ulpgc.tarantino.common.operations.Log - "
                + message + " worker=n" + worker + "-w1 node=n" + worker;
    }
}
