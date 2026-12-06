package org.ulpgc.tarantino.bench.comparison;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComparisonToolTest {

    private static final String SUMMARY_HEADER = "metric,configuration,mean,std_dev,ci_95,p50,p95,p99,unit";

    @TempDir
    Path runs;

    @Test
    void comparesTheDesignsAndTheirScalingOverTheRepetitionsOfTheBlock() throws IOException {
        List<Path> block = new ArrayList<>();
        block.add(designComparison("20261209-100000", 20, 40, 50, 120));
        block.add(designComparison("20261209-110000", 22, 44, 50, 124));
        block.add(designComparison("20261209-120000", 24, 48, 50, 128));
        block.add(run("20261209-130000-grid-backups-3f2a9c1", "index_throughput,\"backups=0\",150.00,0,0,0,0,0,books/s"));
        block.add(run("20261209-140000-grid-backups-3f2a9c1", "index_throughput,\"backups=0\",154.00,0,0,0,0,0,books/s"));
        Path output = runs.resolve("20261210-090000-comparison-4b1d2e3");

        assertEquals(ComparisonTool.DONE, ComparisonTool.run(arguments(output, block)));

        List<String> comparison = Files.readAllLines(output.resolve(ComparisonTool.COMPARISON));
        assertEquals(ComparisonTables.COMPARISON_HEADER, comparison.getFirst());
        assertTrue(comparison.contains("local,\"W1\",index_throughput,3,22.00,2.00,4.97,22.00,24.00,24.00,books/s"), String.join("\n", comparison));
        assertTrue(comparison.contains("grid,\"W4,backups=0\",index_throughput,2,152.00,2.83,25.41,150.00,154.00,154.00,books/s"), String.join("\n", comparison));

        List<String> pairs = Files.readAllLines(output.resolve(ComparisonTool.PAIRS));
        assertTrue(pairs.contains("design-comparison,grid,\"W1\",index_throughput,\"local\",\"grid\",22.00,44.00,22.00,8.31,yes,books/s"), String.join("\n", pairs));
        assertTrue(pairs.contains("grid-backups,grid,\"W4,backups=0\",index_throughput,\"W4\",\"W4,backups=0\",124.00,152.00,28.00,9.95,yes,books/s"), String.join("\n", pairs));

        List<String> scaling = Files.readAllLines(output.resolve(ComparisonTool.SCALING));
        assertTrue(scaling.contains("local,\"W1\",index_throughput,22.00,22.00,1.00,baseline,books/s"), String.join("\n", scaling));
        assertTrue(scaling.contains("grid,\"W4\",index_throughput,124.00,44.00,2.82,machines,books/s"), String.join("\n", scaling));
        assertTrue(scaling.contains("local,\"W2P4\",index_throughput,50.00,22.00,2.27,processes,books/s"), String.join("\n", scaling));
    }

    @Test
    void readsTheTasksOfTheTracedGridRequestsIntoTasksAndTheirRemoteShare() throws IOException {
        Path run = designComparison("20261209-100000", 20, 40, 50, 120);
        String trial = "design-grid-config-W4-rep-1";
        gzip(run.resolve("load").resolve(trial + "-clients-32.csv.gz"),
                "sent_at,path,status,latency_us,request_id,worker,node,index_version,error\n"
                        + "2026-12-09T10:00:00Z,/documents/love,200,812,r1,n1-w1,n1,g1-b12-3f2a9c1e,\n"
                        + "2026-12-09T10:00:01Z,/documents/war+peace,200,915,r2,n2-w1,n2,g1-b12-3f2a9c1e,\n");
        log(run.resolve("logs").resolve(trial).resolve("n1").resolve("worker.log"),
                "worker-1  | 2026-12-09T10:00:00.010Z task name=term-postings request_id=r1 term=love postings=2311 took_us=400 at=2026-12-09T10:00:00.010Z worker=n1-w1 node=n1",
                "worker-1  | 2026-12-09T10:00:01.010Z task name=term-postings request_id=r2 term=war postings=900 took_us=300 at=2026-12-09T10:00:01.010Z worker=n1-w1 node=n1",
                "worker-1  | 2026-12-09T10:00:02.010Z task name=term-postings request_id=r9 term=other postings=1 took_us=999 at=2026-12-09T10:00:02.010Z worker=n1-w1 node=n1");
        log(run.resolve("logs").resolve(trial).resolve("n2").resolve("worker.log"),
                "worker-1  | 2026-12-09T10:00:01.011Z task name=term-postings request_id=r2 term=peace postings=700 took_us=200 at=2026-12-09T10:00:01.011Z worker=n2-w1 node=n2");
        Path output = runs.resolve("20261210-090000-comparison-4b1d2e3");

        ComparisonTool.write(output, List.of(run));

        assertEquals(List.of(RemoteTasks.HEADER, "r1,love,n1-w1,true,400", "r2,war,n1-w1,false,300", "r2,peace,n2-w1,true,200"),
                Files.readAllLines(output.resolve(RemoteTasks.DIRECTORY).resolve(trial + "-clients-32.csv")));
        List<String> comparison = Files.readAllLines(output.resolve(ComparisonTool.COMPARISON));
        assertTrue(comparison.contains("grid,\"W4,clients=32\",remote_task_us,1,300.00,0.00,0.00,300.00,300.00,300.00,us"), String.join("\n", comparison));
        assertTrue(comparison.contains("grid,\"W4,clients=32\",remote_task_share,1,33.33,0.00,0.00,33.33,33.33,33.33,%"), String.join("\n", comparison));
    }

    private Path designComparison(String startedAt, double localW1, double gridW1, double localW2p4, double gridW4) throws IOException {
        return run(startedAt + "-design-comparison-3f2a9c1",
                "index_throughput,\"design=local,config=W1\"," + localW1 + ",0,0,0,0,0,books/s",
                "index_throughput,\"design=grid,config=W1\"," + gridW1 + ",0,0,0,0,0,books/s",
                "index_throughput,\"design=local,config=W2P4\"," + localW2p4 + ",0,0,0,0,0,books/s",
                "index_throughput,\"design=grid,config=W4\"," + gridW4 + ",0,0,0,0,0,books/s");
    }

    private Path run(String runId, String... rows) throws IOException {
        Path run = Files.createDirectories(runs.resolve(runId));
        List<String> lines = new ArrayList<>(List.of(SUMMARY_HEADER));
        lines.addAll(List.of(rows));
        Files.write(run.resolve("summary.csv"), lines);
        return run;
    }

    private static List<String> arguments(Path output, List<Path> block) {
        List<String> arguments = new ArrayList<>(List.of(output.toString()));
        block.stream().map(Path::toString).forEach(arguments::add);
        return arguments;
    }

    private static void gzip(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        try (OutputStream output = new GZIPOutputStream(Files.newOutputStream(file))) {
            output.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void log(Path file, String... lines) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, List.of(lines));
    }
}
