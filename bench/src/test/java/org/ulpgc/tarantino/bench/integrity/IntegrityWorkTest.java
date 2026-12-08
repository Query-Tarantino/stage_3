package org.ulpgc.tarantino.bench.integrity;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntegrityWorkTest {

    private static final String FAULT = """
            {"scenario": "F1-one-node", "design": "local", "configuration": "W4", "stopped_nodes": ["n3"], "failure_kind": "stop",
             "within_tolerance": true, "failed_at": "2026-12-09T10:00:10Z", "restored_at": "2026-12-09T10:00:20Z",
             "recovered_at": "2026-12-09T10:01:00Z"}
            """;
    private static final String STEP_7 = """
            {"data_loss": false, "states": {"in_two_published_batches": []}, "index": {"stale": ["n2-w1"]}}
            """;
    private static final String DOWNLOADED_LINE = "worker-1  | 2026-12-09T10:00:30Z [pool-2] INFO TransitionLog - transition entity=book id=%d"
            + " from=DOWNLOADING to=DOWNLOADED batch_id=- generation=- enqueued_at=- at=2026-12-09T10:00:30Z worker=n1-w1 node=n1";

    @TempDir
    Path run;

    @Test
    void addsTheWorkChecksToTheIntegrityOfStepSeven() throws IOException {
        writeRun(STEP_7, 1342);

        assertEquals(0, IntegrityWork.run(run, readsWith(Map.of(1342, "PUBLISHED"))));

        JsonNode integrity = TarantinoJson.mapper().readTree(Files.readString(run.resolve(IntegrityReport.FILE_NAME)));
        assertEquals("n2-w1", integrity.path("work").path("stale").path(0).asText());
        assertEquals(0, integrity.path("work").path("missing_documents").size());
        assertEquals("n2-w1", integrity.path("index").path("stale").path(0).asText());
        assertFalse(integrity.path("data_loss").asBoolean());
    }

    @Test
    void marksDataLossForADocumentAcknowledgedAndThenLost() throws IOException {
        writeRun(STEP_7, 1342);

        assertEquals(1, IntegrityWork.run(run, readsWith(Map.of(1342, "QUEUED"))));

        JsonNode integrity = TarantinoJson.mapper().readTree(Files.readString(run.resolve(IntegrityReport.FILE_NAME)));
        assertEquals(1342, integrity.path("work").path("missing_documents").path(0).asInt());
        assertTrue(integrity.path("data_loss").asBoolean());
    }

    @Test
    void refusesARunWithoutTheIntegrityOfStepSevenOrItsLogs() throws IOException {
        assertEquals(1, IntegrityWork.run(run, readsWith(Map.of())));

        Files.writeString(run.resolve(IntegrityReport.FILE_NAME), STEP_7);
        assertEquals(1, IntegrityWork.run(run, readsWith(Map.of())));
    }

    private void writeRun(String integrity, int downloadedBook) throws IOException {
        Files.writeString(run.resolve(IntegrityReport.FILE_NAME), integrity);
        Files.writeString(run.resolve("fault.json"), FAULT);
        Files.write(Files.createDirectories(run.resolve("logs").resolve("n1")).resolve("worker.log"),
                List.of(DOWNLOADED_LINE.formatted(downloadedBook)));
    }

    private static WorkReads readsWith(Map<Integer, String> statuses) {
        return new WorkReads() {
            @Override
            public Map<Integer, String> statusesOf(Collection<Integer> bookIds) {
                return bookIds.stream().filter(statuses::containsKey).collect(Collectors.toMap(bookId -> bookId, statuses::get));
            }

            @Override
            public Map<String, List<Integer>> bookIdsOfBatches(int generation, Collection<String> batchIds) {
                return Map.of();
            }
        };
    }
}
