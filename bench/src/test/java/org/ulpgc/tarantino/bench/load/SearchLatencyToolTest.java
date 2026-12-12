package org.ulpgc.tarantino.bench.load;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.stats.SummaryStats;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchLatencyToolTest {

    private static final String B1_HEADER = LoadRecord.CSV_HEADER;

    @TempDir
    Path runDirectory;

    @Test
    void computesAllSixSearchMetricsInStage3UnitsAndFormatForSingleTrialComparisonRuns() throws IOException {
        writePhase(
                "design-grid-config-W4-rep-1-clients-32",
                B1_HEADER,
                "2026-12-08T10:00:00.000Z,/documents/love,200,10000,req-1,n1-w1,n1,1,\"n1-w1,n2-w1\",none",
                "2026-12-08T10:00:00.250Z,/documents/whale,200,20000,req-2,n2-w1,n2,1,n2-w1,none",
                "2026-12-08T10:00:00.500Z,/documents/pride,503,5000,req-3,n3-w1,n3,1,,http_error",
                "2026-12-08T10:00:00.750Z,/documents/night,,15000,,,,,\"\",connection_error",
                "2026-12-08T10:00:01.000Z,/documents/star,,20000000,,,,,\"\",timeout",
                "2026-12-08T10:00:01.500Z,/documents/moon,200,40000,req-6,n1-w1,n1,1,\"n1-w1,n3-w1\",none",
                "2026-12-08T10:00:02.000Z,/documents/sun,200,50000,req-7,n4-w1,n4,1,n4-w1,none");

        assertEquals(SearchLatencyTool.DONE, SearchLatencyTool.run(List.of(runDirectory.toString())));

        List<String> summary = Files.readAllLines(runDirectory.resolve(SummaryStats.FILE_NAME));
        assertEquals(7, summary.size());
        assertEquals("metric,configuration,mean,std_dev,ci_95,p50,p95,p99,unit", summary.get(0));
        assertEquals("search_throughput,\"design=grid,config=W4,clients=32\",2.00,0.00,0.00,2.00,2.00,2.00,requests/s", summary.get(1));
        assertEquals("search_latency_mean,\"design=grid,config=W4,clients=32\",30.00,0.00,0.00,20.00,50.00,50.00,ms", summary.get(2));
        assertEquals("search_latency_p95,\"design=grid,config=W4,clients=32\",50.00,0.00,0.00,20.00,50.00,50.00,ms", summary.get(3));
        assertEquals("search_latency_max,\"design=grid,config=W4,clients=32\",50.00,0.00,0.00,20.00,50.00,50.00,ms", summary.get(4));
        assertEquals("search_errors,\"design=grid,config=W4,clients=32\",2.00,0.00,0.00,2.00,2.00,2.00,requests", summary.get(5));
        assertEquals("search_timeouts,\"design=grid,config=W4,clients=32\",1.00,0.00,0.00,1.00,1.00,1.00,requests", summary.get(6));
    }

    @Test
    void readsReorderedColumnsPreservesComputedByAndAggregatesAcrossRepetitionsAndClientCounts() throws IOException {
        String reorderedHeader = "error_kind,computed_by,request_id,latency_us,status,instant,path";
        writePhase(
                "design-local-config-W2P4-rep-1-clients-8",
                reorderedHeader,
                "none,\"n1-w1,n2-w1\",req-a,10000,200,2026-12-08T10:00:00Z,/documents/a",
                "none,n1-w1,req-b,30000,200,2026-12-08T10:00:01Z,/documents/b");
        writePhase(
                "design-local-config-W2P4-rep-2-clients-8",
                reorderedHeader,
                "none,n2-w1,req-c,50000,200,2026-12-08T11:00:00Z,/documents/c",
                "none,n2-w1,req-d,70000,200,2026-12-08T11:00:02Z,/documents/d");
        writePhase(
                "design-local-config-W2P4-rep-1-clients-32",
                B1_HEADER,
                "2026-12-08T12:00:00Z,/documents/e,200,80000,req-e,n1-w1,n1,1,n1-w1,none",
                "2026-12-08T12:00:01Z,/documents/f,200,120000,req-f,n1-w1,n1,1,n1-w1,none");

        assertEquals(SearchLatencyTool.DONE, SearchLatencyTool.run(List.of(runDirectory.toString())));

        List<String> summary = Files.readAllLines(runDirectory.resolve(SummaryStats.FILE_NAME));
        assertEquals(1 + 2 * 6, summary.size());
        assertTrue(summary.get(1).startsWith("search_throughput,\"design=local,config=W2P4,clients=8\",1.50,"));
        assertTrue(summary.get(2).startsWith("search_latency_mean,\"design=local,config=W2P4,clients=8\",40.00,"));
        assertTrue(summary.get(4).startsWith("search_latency_max,\"design=local,config=W2P4,clients=8\",50.00,"));
        assertTrue(summary.get(7).startsWith("search_throughput,\"design=local,config=W2P4,clients=32\",2.00,"));
    }

    @Test
    void supportsFilteringByExplicitTrialWithoutDuplicatingOtherTrials() throws IOException {
        writePhase(
                "design-local-config-W1-rep-1-clients-8",
                B1_HEADER,
                "2026-12-08T10:00:00Z,/documents/a,200,10000,req-1,n1-w1,n1,1,n1-w1,none",
                "2026-12-08T10:00:01Z,/documents/b,200,20000,req-2,n1-w1,n1,1,n1-w1,none");
        writePhase(
                "design-grid-config-W1-rep-1-clients-8",
                B1_HEADER,
                "2026-12-08T11:00:00Z,/documents/a,200,30000,req-3,n1-w1,n1,1,n1-w1,none",
                "2026-12-08T11:00:01Z,/documents/b,200,40000,req-4,n1-w1,n1,1,n1-w1,none");

        assertEquals(
                SearchLatencyTool.DONE,
                SearchLatencyTool.run(List.of(runDirectory.toString(), "design-grid-config-W1-rep-1")));

        List<String> summary = Files.readAllLines(runDirectory.resolve(SummaryStats.FILE_NAME));
        assertEquals(7, summary.size());
        assertTrue(summary.stream().skip(1).allMatch(row -> row.contains("design=grid,config=W1,clients=8")));
    }

    @Test
    void omitsLatencyMetricsRatherThanInventingZeroesOnEmptyOrAllErrorCsvs() throws IOException {
        writePhase("backups-0-rep-1-clients-8", B1_HEADER);
        writePhase(
                "backups-0-rep-1-clients-16",
                B1_HEADER,
                "2026-12-08T10:00:00Z,/documents/a,503,4000,req-1,n1-w1,n1,1,,http_error",
                "2026-12-08T10:00:01Z,/documents/b,,20000000,,,,,\"\",timeout",
                "2026-12-08T10:00:02Z,/documents/c,,3000,,,,,\"\",connection_error");

        assertEquals(SearchLatencyTool.DONE, SearchLatencyTool.run(List.of(runDirectory.toString())));

        List<String> summary = Files.readAllLines(runDirectory.resolve(SummaryStats.FILE_NAME));
        assertEquals(1 + 2 * 3, summary.size());
        assertFalse(summary.stream().anyMatch(row -> row.startsWith("search_latency_")));
        assertEquals("search_throughput,\"backups=0,clients=8\",0.00,0.00,0.00,0.00,0.00,0.00,requests/s", summary.get(1));
        assertEquals("search_errors,\"backups=0,clients=8\",0.00,0.00,0.00,0.00,0.00,0.00,requests", summary.get(2));
        assertEquals("search_timeouts,\"backups=0,clients=8\",0.00,0.00,0.00,0.00,0.00,0.00,requests", summary.get(3));
        assertEquals("search_throughput,\"backups=0,clients=16\",0.00,0.00,0.00,0.00,0.00,0.00,requests/s", summary.get(4));
        assertEquals("search_errors,\"backups=0,clients=16\",2.00,0.00,0.00,2.00,2.00,2.00,requests", summary.get(5));
        assertEquals("search_timeouts,\"backups=0,clients=16\",1.00,0.00,0.00,1.00,1.00,1.00,requests", summary.get(6));
    }

    @Test
    void failsExplicitlyOnMalformedCsvMissingColumnsMissingFilesAndWrongUsage() throws IOException {
        assertEquals(SearchLatencyTool.WRONG_USAGE, SearchLatencyTool.run(List.of()));
        assertEquals(SearchLatencyTool.WRONG_USAGE, SearchLatencyTool.run(List.of(runDirectory.toString(), "bad-trial")));
        assertEquals(SearchLatencyTool.FAILED, SearchLatencyTool.run(List.of(runDirectory.toString())));

        writePhase(
                "design-local-config-W1-rep-1-clients-4",
                B1_HEADER,
                "2026-12-08T10:00:00Z,/documents/a,200,-5,req-1,n1-w1,n1,1,n1-w1,none");
        assertEquals(SearchLatencyTool.FAILED, SearchLatencyTool.run(List.of(runDirectory.toString())));
        assertFalse(Files.exists(runDirectory.resolve(SummaryStats.FILE_NAME)));
    }

    private void writePhase(String stem, String header, String... rows) throws IOException {
        Path load = Files.createDirectories(runDirectory.resolve("load"));
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(load.resolve(stem + ".csv.gz")))) {
            StringBuilder csv = new StringBuilder(header).append('\n');
            for (String row : rows) {
                csv.append(row).append('\n');
            }
            out.write(csv.toString().getBytes(StandardCharsets.UTF_8));
        }
    }
}
