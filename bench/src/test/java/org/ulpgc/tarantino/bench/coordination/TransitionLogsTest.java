package org.ulpgc.tarantino.bench.coordination;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TransitionLogsTest {

    private static final String TRANSITION = " INFO org.ulpgc.tarantino.common.operations.TransitionLog - transition ";

    @Test
    void readsEachTrialFromTheLogsOfEveryNodeAsCollectShLeavesThemOnTheLab(@TempDir Path logs) throws IOException {
        write(logs.resolve("design-grid-config-W2-rep-1").resolve("n1").resolve("worker.log"), 11);
        write(logs.resolve("design-grid-config-W2-rep-1").resolve("n2").resolve("worker.log"), 84);
        write(logs.resolve("design-local-config-W2-rep-1").resolve("worker.log"), 1342);

        Map<String, List<TransitionLine>> byTrial = TransitionLogs.byTrial(logs);

        assertEquals(List.of("11", "84"), byTrial.get("design-grid-config-W2-rep-1").stream().map(TransitionLine::id).toList());
        assertEquals(List.of("1342"), byTrial.get("design-local-config-W2-rep-1").stream().map(TransitionLine::id).toList());
    }

    private static void write(Path log, int bookId) throws IOException {
        Files.createDirectories(log.getParent());
        Files.writeString(log, "2026-12-10T09:00:00Z" + TRANSITION + "entity=book id=" + bookId
                + " from=QUEUED to=DOWNLOADING batch_id=- generation=- enqueued_at=- at=2026-12-10T09:00:00Z worker=n1-w1 node=n1\n");
    }
}
