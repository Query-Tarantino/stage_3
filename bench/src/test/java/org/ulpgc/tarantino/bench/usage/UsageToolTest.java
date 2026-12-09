package org.ulpgc.tarantino.bench.usage;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.bench.record.NodeHostSample;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.fault.FaultRun;
import org.ulpgc.tarantino.bench.stats.SummaryStats;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.function.IntToDoubleFunction;
import java.util.stream.IntStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UsageToolTest {

    private static final Instant START = Instant.parse("2026-12-10T09:00:00Z");
    private static final Instant FAILED_AT = START.plusSeconds(10);
    private static final Instant RESTORED_AT = START.plusSeconds(20);
    private static final String TRIAL = "design-grid-config-W2-rep-1";
    private static final long MIB = 1 << 20;
    private static final String STATS_HEADER = "instant,container,cpu_percent,memory_bytes";
    private static final String FAULT_LOAD_HEADER = "sequence,scheduled_at,started_at,completed_at,path,kind,status,"
            + "latency_us,request_id,worker,node,index_version,error_kind,probe";
    private static final String TRANSITION = " INFO org.ulpgc.tarantino.common.operations.TransitionLog - transition ";

    @Test
    void addsTheUseOfEveryNodeAndProcessInEachPeriodOfAFaultRun(@TempDir Path run) throws IOException {
        Files.writeString(run.resolve(FaultRun.FILE_NAME), TarantinoJson.write(new FaultRun("F1-one-node", "grid", "W4",
                List.of("n3"), "stop", true, FAILED_AT, RESTORED_AT, null)));
        writeGzip(run.resolve("load").resolve("fault-load.csv.gz"), FAULT_LOAD_HEADER, IntStream.rangeClosed(0, 30)
                .mapToObj(second -> (second + 1) + "," + START.plusSeconds(second) + ",,,/documents/a,query,,,,,,,cancelled,")
                .toList());
        writeHost(run, "n1", second -> second < 10 ? 50.0 : 150.0);
        writeStats(run, "n1");

        assertEquals(UsageTool.DONE, UsageTool.run(List.of(run.toString())));

        List<String> summary = Files.readAllLines(run.resolve(SummaryStats.FILE_NAME));
        assertTrue(summary.contains("node_cpu,\"scenario=F1-one-node,design=grid,period=before,node=n1\","
                + "50.00,0.00,0.00,50.00,50.00,50.00,%"));
        assertTrue(summary.contains("node_cpu,\"scenario=F1-one-node,design=grid,period=during,node=n1\","
                + "150.00,0.00,0.00,150.00,150.00,150.00,%"));
        assertTrue(summary.contains("node_network_in_mib,\"scenario=F1-one-node,design=grid,period=before,node=n1\","
                + "9.00,0.00,0.00,9.00,9.00,9.00,MiB"));
        assertTrue(summary.contains("node_network_out,\"scenario=F1-one-node,design=grid,period=before,node=n1\","
                + "2.00,0.00,0.00,2.00,2.00,2.00,MiB/s"));
        assertTrue(summary.contains("process_memory_max,\"scenario=F1-one-node,design=grid,period=before,node=n1,"
                + "process=worker\",109.00,0.00,0.00,109.00,109.00,109.00,MiB"));
        assertTrue(summary.stream().anyMatch(row -> row.contains("process=mongo")));
        assertTrue(summary.stream().anyMatch(row -> row.contains("process=worker2")));
        assertFalse(summary.stream().anyMatch(row -> row.contains("bench-run")));
    }

    @Test
    void addsTheUseOfIngestionAndIndexingAndOfEachReadableSearchPhaseOfATrial(@TempDir Path run) throws IOException {
        Path log = Files.createDirectories(run.resolve("logs").resolve(TRIAL).resolve("n1")).resolve("worker.log");
        Files.write(log, List.of(book("QUEUED", "DOWNLOADING", START), book("DOWNLOADING", "DOWNLOADED", START.plusSeconds(2)),
                book("DOWNLOADED", "INDEXING", START.plusSeconds(3)),
                START.plusSeconds(8) + TRANSITION + "entity=batch id=b from=WRITING to=PUBLISHED batch_id=- generation=1"
                        + " enqueued_at=- at=" + START.plusSeconds(8) + " worker=n1-w1 node=n1"));
        writeGzip(run.resolve("load").resolve(TRIAL + "-clients-16.csv.gz"),
                "instant,path,status,latency_us,request_id,worker,node,index_version,computed_by,error_kind",
                List.of(START.plusSeconds(12) + ",/documents/a,200,10,r1,n1-w1,n1,v,n1-w1,",
                        START.plusSeconds(20) + ",/documents/a,200,10,r2,n1-w1,n1,v,n1-w1,"));
        Files.write(run.resolve("load").resolve(TRIAL + "-clients-32.csv.gz"), List.of("not a gzip file"));
        writeHost(run, "n1", second -> second < 10 ? 50.0 : 150.0);

        assertEquals(UsageTool.DONE, UsageTool.run(List.of(run.toString(), TRIAL)));

        List<String> summary = Files.readAllLines(run.resolve(SummaryStats.FILE_NAME));
        assertTrue(summary.contains("node_cpu,\"design=grid,config=W2,phase=ingestion-indexing,node=n1\","
                + "50.00,0.00,0.00,50.00,50.00,50.00,%"));
        assertTrue(summary.contains("node_cpu,\"design=grid,config=W2,clients=16,node=n1\","
                + "150.00,0.00,0.00,150.00,150.00,150.00,%"));
        assertFalse(summary.stream().anyMatch(row -> row.contains("clients=32")));
    }

    @Test
    void refusesAFaultRunWhoseFaultWasNotRestored(@TempDir Path run) throws IOException {
        Files.writeString(run.resolve(FaultRun.FILE_NAME), TarantinoJson.write(new FaultRun("F1-one-node", "grid", "W4",
                List.of("n3"), "stop", true, FAILED_AT, null, null)));
        writeHost(run, "n1", second -> 50.0);

        assertEquals(UsageTool.FAILED, UsageTool.run(List.of(run.toString())));
        assertFalse(Files.exists(run.resolve(SummaryStats.FILE_NAME)));
    }

    @Test
    void addsNothingWithoutRecordedNodesAndRefusesAWrongTrial(@TempDir Path run) throws IOException {
        Files.writeString(run.resolve(FaultRun.FILE_NAME), TarantinoJson.write(new FaultRun("F1-one-node", "local", "W4",
                List.of("n3"), "stop", true, FAILED_AT, RESTORED_AT, null)));
        writeGzip(run.resolve("load").resolve("fault-load.csv.gz"), FAULT_LOAD_HEADER,
                List.of("1," + START + ",,,/documents/a,query,,,,,,,cancelled,"));

        assertEquals(UsageTool.FAILED, UsageTool.run(List.of(run.toString())));
        assertFalse(Files.exists(run.resolve(SummaryStats.FILE_NAME)));
        assertEquals(UsageTool.WRONG_USAGE, UsageTool.run(List.of(run.toString(), "design-grid")));
        assertEquals(UsageTool.WRONG_USAGE, UsageTool.run(List.of()));
    }

    private static void writeHost(Path run, String node, IntToDoubleFunction cpu) throws IOException {
        Path csv = Files.createDirectories(run.resolve("nodes").resolve(node)).resolve("host.csv");
        Files.write(csv, IntStream.rangeClosed(0, 30).mapToObj(second -> START.plusSeconds(second) + "," + cpu.applyAsDouble(second)
                + "," + (100 + second) * MIB + "," + second * MIB + "," + 2L * second * MIB).toList());
        Files.writeString(csv, NodeHostSample.CSV_HEADER + System.lineSeparator() + Files.readString(csv));
    }

    private static void writeStats(Path run, String node) throws IOException {
        Path csv = Files.createDirectories(run.resolve("nodes").resolve(node)).resolve("stats.csv");
        Files.write(csv, IntStream.rangeClosed(0, 30).boxed().flatMap(second -> List.of(
                START.plusSeconds(second) + ",tarantino-worker-1,80.0," + (100 + second) * MIB,
                START.plusSeconds(second) + ",tarantino-mongo-1,10.0," + 300 * MIB,
                START.plusSeconds(second) + ",tarantino-worker2-1,40.0," + 200 * MIB,
                START.plusSeconds(second) + ",bench-run-1a2b,5.0," + MIB).stream()).toList());
        Files.writeString(csv, STATS_HEADER + System.lineSeparator() + Files.readString(csv));
    }

    private static void writeGzip(Path file, String header, List<String> rows) throws IOException {
        Files.createDirectories(file.getParent());
        try (OutputStream gzip = new GZIPOutputStream(Files.newOutputStream(file))) {
            gzip.write((header + "\n" + String.join("\n", rows) + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String book(String from, String to, Instant at) {
        return at + TRANSITION + "entity=book id=1 from=" + from + " to=" + to + " batch_id=b generation=1 enqueued_at=- at="
                + at + " worker=n1-w1 node=n1";
    }
}
