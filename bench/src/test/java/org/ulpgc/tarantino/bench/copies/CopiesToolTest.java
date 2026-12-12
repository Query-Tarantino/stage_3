package org.ulpgc.tarantino.bench.copies;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.stats.SummaryStats;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class CopiesToolTest {

    private static final String GRID_TRIAL = "design-grid-config-W2P4-rep-1";
    private static final long MEBIBYTE = 1024L * 1024L;

    @Test
    void addsWhatTheIndexAndItsBackupsCostEachWorkerAndTheDocumentsEachNode(@TempDir Path run) throws IOException {
        placement(run, GRID_TRIAL, "n1-w1", "n1", 200.0, 500.0, "{\"backup_cost_mb\": 100.0}", 300 * MEBIBYTE);
        placement(run, GRID_TRIAL, "n1-w2", "n1", 220.0, 480.0, "{\"backup_cost_mb\": 60.0}", 300 * MEBIBYTE);
        placement(run, GRID_TRIAL, "n2-w1", "n2", 210.0, 450.0, "{\"backup_cost_mb\": 90.0}", 290 * MEBIBYTE);

        assertEquals(CopiesTool.DONE, CopiesTool.run(run, GRID_TRIAL, OptionalDouble::empty));

        assertEquals(List.of(
                        "metric,configuration,mean,std_dev,ci_95,p50,p95,p99,unit",
                        "index_memory,\"design=grid,config=W2P4\",183.33,28.87,71.71,200.00,200.00,200.00,MiB",
                        "index_backup_memory,\"design=grid,config=W2P4\",83.33,20.82,51.71,90.00,100.00,100.00,MiB",
                        "document_bytes,\"design=grid,config=W2P4\",295.00,7.07,63.53,290.00,300.00,300.00,MiB"),
                Files.readAllLines(run.resolve(SummaryStats.FILE_NAME)));
    }

    @Test
    void countsNoBackupInDesignLocal(@TempDir Path run) throws IOException {
        placement(run, "design-local-config-W1-rep-1", "n1-w1", "n1", 200.0, 650.0, "null", 600 * MEBIBYTE);

        assertEquals(CopiesTool.DONE, CopiesTool.run(run, "design-local-config-W1-rep-1", () -> OptionalDouble.of(512.0)));

        List<String> rows = Files.readAllLines(run.resolve(SummaryStats.FILE_NAME));
        assertEquals("index_memory,\"design=local,config=W1\",450.00,0.00,0.00,450.00,450.00,450.00,MiB", rows.get(1));
        assertEquals("index_backup_memory,\"design=local,config=W1\",0.00,0.00,0.00,0.00,0.00,0.00,MiB", rows.get(2));
        assertEquals("index_store,\"design=local,config=W1\",512.00,0.00,0.00,512.00,512.00,512.00,MiB", rows.get(4));
    }

    @Test
    void addsNoRowWhenTheIndexStatusCannotBeRead(@TempDir Path run) throws IOException {
        placement(run, "design-local-config-W1-rep-1", "n1-w1", "n1", 200.0, 650.0, "null", 600 * MEBIBYTE);

        assertEquals(CopiesTool.FAILED, CopiesTool.run(run, "design-local-config-W1-rep-1", () -> {
            throw new IllegalStateException("/index/status answered 503");
        }));
        assertFalse(Files.exists(run.resolve(SummaryStats.FILE_NAME)));
    }

    @Test
    void addsNothingForATrialWithoutBothPlacementsOfAnyWorker(@TempDir Path run) throws IOException {
        Path trial = Files.createDirectories(run.resolve("placement").resolve(GRID_TRIAL));
        Files.writeString(trial.resolve("n1-w1-loaded.json"), "{\"heap_used_mb\": 500.0}");

        assertEquals(CopiesTool.FAILED, CopiesTool.run(run, GRID_TRIAL, OptionalDouble::empty));
        assertFalse(Files.exists(run.resolve(SummaryStats.FILE_NAME)));
    }

    private static void placement(Path run, String trial, String worker, String node, double emptyHeap, double loadedHeap,
                                  String grid, long documentBytes) throws IOException {
        Path directory = Files.createDirectories(run.resolve("placement").resolve(trial));
        Files.writeString(directory.resolve(worker + "-empty.json"), """
                {"worker_id": "%s", "node": "%s", "heap_used_mb": %s, "documents": 0, "document_bytes": 0, "grid": %s}
                """.formatted(worker, node, emptyHeap, grid));
        Files.writeString(directory.resolve(worker + "-loaded.json"), """
                {"worker_id": "%s", "node": "%s", "heap_used_mb": %s, "documents": 1400, "document_bytes": %d, "grid": %s}
                """.formatted(worker, node, loadedHeap, documentBytes, grid));
    }
}
