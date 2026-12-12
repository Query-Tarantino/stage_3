package org.ulpgc.tarantino.bench.comparison;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.manifest.CommandRunner;
import org.ulpgc.tarantino.bench.manifest.GitState;
import org.ulpgc.tarantino.bench.manifest.Manifest;
import org.ulpgc.tarantino.bench.manifest.Trial;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComparisonToolTest {

    private static final String SUMMARY_HEADER = "metric,configuration,mean,std_dev,ci_95,p50,p95,p99,unit";
    private static final String BLOCK_COMMIT = "3f2a9c1";
    private static final String OWN_COMMIT = "4b1d2e3";
    private static final String GRID_W4 = "design-grid-config-W4-rep-1";
    private static final CommandRunner GIT = command -> command.contains("--short") ? OWN_COMMIT
            : command.contains("--abbrev-ref") ? "dev" : "";

    @TempDir
    Path runs;

    @Test
    void comparesTheDesignsAndTheirScalingOverTheRepetitionsOfTheBlock() throws IOException {
        List<Path> block = new ArrayList<>();
        block.add(designComparison("20261209-100000", 1, 20, 40, 50, 120, 3));
        block.add(designComparison("20261209-110000", 2, 22, 44, 50, 124, 3));
        block.add(designComparison("20261209-120000", 3, 24, 48, 50, 128, 3));
        block.add(run("20261209-130000-grid-backups-3f2a9c1", List.of("backups-0-rep-1"),
                "index_throughput,\"backups=0\",150.00,0,0,0,0,0,books/s"));
        block.add(run("20261209-140000-grid-backups-3f2a9c1", List.of("backups-0-rep-2"),
                "index_throughput,\"backups=0\",154.00,0,0,0,0,0,books/s"));

        Path output = ComparisonTool.compare(block, GIT);

        assertTrue(output.getFileName().toString().matches("\\d{8}-\\d{6}-comparison-" + OWN_COMMIT));
        assertTrue(Manifest.readFrom(output).command().containsAll(block.stream().map(Path::toString).toList()));
        List<String> comparison = Files.readAllLines(output.resolve(ComparisonTool.COMPARISON));
        assertEquals(ComparisonTables.COMPARISON_HEADER, comparison.getFirst());
        assertContains(comparison, "local,\"W1\",index_throughput,3,22.00,2.00,4.97,,,,books/s");
        assertContains(comparison, "grid,\"W4,backups=0\",index_throughput,2,152.00,2.83,25.41,,,,books/s");

        List<String> pairs = Files.readAllLines(output.resolve(ComparisonTool.PAIRS));
        assertContains(pairs, "design-comparison,,\"W1\",index_throughput,\"local\",\"grid\",22.00,44.00,22.00,8.31,yes,books/s");
        assertContains(pairs, "grid-backups,grid,\"W4,backups=0\",index_throughput,\"W4\",\"W4,backups=0\",124.00,152.00,28.00,9.95,yes,books/s");

        List<String> scaling = Files.readAllLines(output.resolve(ComparisonTool.SCALING));
        assertTrue(scaling.stream().noneMatch(line -> line.contains("\"W1\"")), String.join("\n", scaling));
        assertContains(scaling, "grid,\"W4\",index_throughput,124.00,44.00,2.82,machines,books/s");
        assertContains(scaling, "local,\"W2P4\",index_throughput,50.00,22.00,2.27,processes,books/s");
        assertContains(scaling, "grid,\"W4\",search_errors,3.00,0.00,,machines,requests");
    }

    @Test
    void comparesTheDesignsOnOneComputerAgainstOneWorkerProcess() throws IOException {
        List<Path> block = new ArrayList<>();
        for (int repetition = 1; repetition <= 3; repetition++) {
            block.add(run("2026121" + repetition + "-100000-local-comparison-" + BLOCK_COMMIT,
                    List.of("design-local-config-P1-rep-" + repetition, "design-grid-config-P1-rep-" + repetition,
                            "design-local-config-P4-rep-" + repetition, "design-grid-config-P4-rep-" + repetition),
                    "index_throughput,\"design=local,config=P1\"," + (9 + repetition) + ",0,0,0,0,0,books/s",
                    "index_throughput,\"design=grid,config=P1\"," + (40 + repetition) + ",0,0,0,0,0,books/s",
                    "index_throughput,\"design=local,config=P4\"," + (20 + repetition) + ",0,0,0,0,0,books/s",
                    "index_throughput,\"design=grid,config=P4\"," + (80 + repetition) + ",0,0,0,0,0,books/s"));
        }

        Path output = ComparisonTool.compare(block, GIT);

        assertContains(Files.readAllLines(output.resolve(ComparisonTool.COMPARISON)),
                "grid,\"P4\",index_throughput,3,82.00,1.00,2.48,,,,books/s");
        assertContains(Files.readAllLines(output.resolve(ComparisonTool.PAIRS)),
                "local-comparison,,\"P1\",index_throughput,\"local\",\"grid\",11.00,42.00,31.00,2.27,yes,books/s");
        List<String> scaling = Files.readAllLines(output.resolve(ComparisonTool.SCALING));
        assertTrue(scaling.stream().noneMatch(line -> line.contains("\"P1\"")), String.join("\n", scaling));
        assertContains(scaling, "local,\"P4\",index_throughput,22.00,11.00,2.00,processes,books/s");
        assertContains(scaling, "grid,\"P4\",index_throughput,82.00,42.00,1.95,processes,books/s");
    }

    @Test
    void refusesARunWithTwoRepetitionsOfOneConfiguration() throws IOException {
        Path run = run("20261209-100000-design-comparison-3f2a9c1",
                List.of("design-local-config-W1-rep-1", "design-local-config-W1-rep-2"),
                "index_throughput,\"design=local,config=W1\",21.00,1.41,12.71,0,0,0,books/s");

        assertThrows(IllegalArgumentException.class, () -> ComparisonTool.compare(List.of(run), GIT));
    }

    @Test
    void refusesRunsOfTwoCommitsAndRowsItCannotRead() throws IOException {
        Path first = designComparison("20261209-100000", 1, 20, 40, 50, 120, 3);
        Path other = Files.createDirectories(runs.resolve("20261209-110000-design-comparison-9e8d7c6"));
        manifest(other, "9e8d7c6", List.of("design-local-config-W1-rep-2"));
        Files.write(other.resolve("summary.csv"), List.of(SUMMARY_HEADER, "index_throughput,design=local,22.0,0,0,0,0,0,books/s"));

        assertThrows(IllegalArgumentException.class, () -> ComparisonTool.compare(List.of(first, other), GIT));
        manifest(other, BLOCK_COMMIT, List.of("design-local-config-W1-rep-2"));
        assertThrows(IllegalArgumentException.class, () -> ComparisonTool.compare(List.of(first, other), GIT));
    }

    @Test
    void readsTheTracedGridTasksIntoTasksWithTheirRoundTripsAndRemoteShare() throws IOException {
        Path run = designComparison("20261209-100000", 1, 20, 40, 50, 120, 3);
        gzip(run.resolve("load").resolve(GRID_W4 + "-clients-32.csv.gz"),
                "sent_at,path,status,latency_us,request_id,worker,node,index_version,error\n"
                        + "2026-12-09T10:00:00Z,/documents/love,200,812,r1,n1-w1,n1,g1-b12-3f2a9c1e,\n"
                        + "2026-12-09T10:00:01Z,/documents/war+peace,503,915,r2,n1-w1,n1,,\n");
        log(run.resolve("logs").resolve(GRID_W4).resolve("n1").resolve("worker.log"),
                "worker-1  | 2026-12-09T10:00:00.010Z task name=term-postings-rpc request_id=r1 term=love status=ok target_owner=n1-w1 target_remote=false owner=n1-w1 remote=false roundtrip_us=300 at=2026-12-09T10:00:00.010Z worker=n1-w1 node=n1",
                "worker-1  | 2026-12-09T10:00:00.009Z task name=term-postings request_id=r1 term=love postings=2311 took_us=100 at=2026-12-09T10:00:00.009Z worker=n1-w1 node=n1",
                "worker-1  | 2026-12-09T10:00:01.010Z task name=term-postings-rpc request_id=r2 term=war status=ok target_owner=n2-w1 target_remote=true owner=n2-w1 remote=true roundtrip_us=1200 at=2026-12-09T10:00:01.010Z worker=n1-w1 node=n1",
                "worker-1  | 2026-12-09T10:00:06.010Z task name=term-postings-rpc request_id=r2 term=peace status=timeout target_owner=n2-w1 target_remote=true owner=- remote=- roundtrip_us=5000000 at=2026-12-09T10:00:06.010Z worker=n1-w1 node=n1",
                "worker-1  | 2026-12-09T10:00:00.020Z task name=term-postings-rpc request_id=r1 term=pride status=ok target_owner=n2-w1 target_remote=true owner=n2-w1 remote=true roundtrip_us=900 at=2026-12-09T10:00:00.020Z worker=n1-w1 node=n1",
                "worker-1  | 2026-12-09T10:00:02.010Z task name=term-postings-rpc request_id=r9 term=other status=ok target_owner=n1-w1 target_remote=false owner=n1-w1 remote=false roundtrip_us=999 at=2026-12-09T10:00:02.010Z worker=n1-w1 node=n1");
        log(run.resolve("logs").resolve(GRID_W4).resolve("n2").resolve("worker.log"),
                "worker-1  | 2026-12-09T10:00:01.009Z task name=term-postings request_id=r2 term=war postings=900 took_us=400 at=2026-12-09T10:00:01.009Z worker=n2-w1 node=n2");

        Path output = ComparisonTool.compare(List.of(run), GIT);

        assertEquals(List.of(RemoteTasks.HEADER,
                        "r1,love,ok,n1-w1,false,n1-w1,false,n1-w1,n1,n1,300,100,2311",
                        "r2,war,ok,n2-w1,true,n2-w1,true,n1-w1,n1,n2,1200,400,900",
                        "r2,peace,timeout,n2-w1,true,-,-,n1-w1,n1,,5000000,,",
                        "r1,pride,ok,n2-w1,true,n2-w1,true,n1-w1,n1,,900,,"),
                Files.readAllLines(output.resolve(RemoteTasks.DIRECTORY).resolve(GRID_W4 + "-clients-32.csv")));
        List<String> comparison = Files.readAllLines(output.resolve(ComparisonTool.COMPARISON));
        assertContains(comparison, "grid,\"W4,clients=32\",local_task_roundtrip_us,1,300.00,0.00,0.00,300.00,300.00,300.00,us");
        assertContains(comparison, "grid,\"W4,clients=32\",remote_task_roundtrip_us,1,1200.00,0.00,0.00,1200.00,1200.00,1200.00,us");
        assertContains(comparison, "grid,\"W4,clients=32\",remote_task_exec_us,1,400.00,0.00,0.00,400.00,400.00,400.00,us");
        assertContains(comparison, "grid,\"W4,clients=32\",remote_task_share,1,50.00,0.00,0.00,,,,%");
        assertContains(comparison, "grid,\"W4,clients=32\",task_failures,1,1.00,0.00,0.00,,,,tasks");
        assertContains(comparison, "grid,\"W4,clients=32\",task_orphans,1,1.00,0.00,0.00,,,,tasks");
    }

    @Test
    void takesTheTrialsOfARunFromItsLogsWhenItsManifestRecordsNone() throws IOException {
        Path run = Files.createDirectories(runs.resolve("20261209-100000-design-comparison-" + BLOCK_COMMIT));
        manifest(run, BLOCK_COMMIT, List.of());
        Files.createDirectories(run.resolve("logs").resolve("design-local-config-W1-rep-1"));
        Files.createDirectories(run.resolve("logs").resolve("design-local-config-W2P4-rep-1"));
        Files.write(run.resolve("summary.csv"), List.of(SUMMARY_HEADER,
                "index_throughput,\"design=local,config=W1\",20,0,0,0,0,0,books/s",
                "index_throughput,\"design=local,config=W2P4\",50,0,0,0,0,0,books/s"));

        Path output = ComparisonTool.compare(List.of(run), GIT);

        assertContains(Files.readAllLines(output.resolve(ComparisonTool.SCALING)),
                "local,\"W2P4\",index_throughput,50.00,20.00,2.50,processes,books/s");
    }

    @Test
    void refusesARepetitionPassedTwiceInTwoRuns() throws IOException {
        Path first = designComparison("20261209-100000", 1, 20, 40, 50, 120, 3);
        Path rerun = designComparison("20261209-150000", 1, 21, 41, 51, 121, 3);

        assertThrows(IllegalArgumentException.class, () -> ComparisonTool.compare(List.of(first, rerun), GIT));
    }

    @Test
    void removesItsRunWhenTheComparisonFailsHalfway() throws IOException {
        Path run = designComparison("20261209-100000", 1, 20, 40, 50, 120, 3);
        gzip(run.resolve("load").resolve(GRID_W4 + "-clients-32.csv.gz"), "sent_at,path,status\n");

        assertThrows(IllegalArgumentException.class, () -> ComparisonTool.compare(List.of(run), GIT));

        try (var paths = Files.list(runs)) {
            assertEquals(List.of(run), paths.toList());
        }
    }

    private Path designComparison(String startedAt, int repetition, double localW1, double gridW1, double localW2p4,
                                  double gridW4, double gridW4Errors) throws IOException {
        return run(startedAt + "-design-comparison-" + BLOCK_COMMIT,
                List.of("design-local-config-W1-rep-" + repetition, "design-grid-config-W1-rep-" + repetition,
                        "design-local-config-W2P4-rep-" + repetition, "design-grid-config-W4-rep-" + repetition),
                "index_throughput,\"design=local,config=W1\"," + localW1 + ",0,0,0,0,0,books/s",
                "index_throughput,\"design=grid,config=W1\"," + gridW1 + ",0,0,0,0,0,books/s",
                "index_throughput,\"design=local,config=W2P4\"," + localW2p4 + ",0,0,0,0,0,books/s",
                "index_throughput,\"design=grid,config=W4\"," + gridW4 + ",0,0,0,0,0,books/s",
                "search_errors,\"design=grid,config=W1\",0,0,0,0,0,0,requests",
                "search_errors,\"design=grid,config=W4\"," + gridW4Errors + ",0,0,0,0,0,requests");
    }

    private Path run(String runId, List<String> trials, String... rows) throws IOException {
        Path run = Files.createDirectories(runs.resolve(runId));
        manifest(run, BLOCK_COMMIT, trials);
        List<String> lines = new ArrayList<>(List.of(SUMMARY_HEADER));
        lines.addAll(List.of(rows));
        Files.write(run.resolve("summary.csv"), lines);
        return run;
    }

    private static void manifest(Path run, String commit, List<String> trials) {
        new Manifest(run.getFileName().toString(), new GitState(commit, true, "dev"), List.of(), Instant.now(), Instant.now(),
                null, null, Map.of(), null, List.of(), Map.of(), 0,
                trials.stream().map(trial -> new Trial(trial, Map.of(), Map.of())).toList()).writeTo(run);
    }

    private static void assertContains(List<String> lines, String line) {
        assertTrue(lines.contains(line), String.join("\n", lines));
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
