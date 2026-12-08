package org.ulpgc.tarantino.bench.freshness;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FreshnessToolTest {

    private static final String RUN_ID = "20261209-101500-index-freshness-grid-3f2a9c1";

    @TempDir
    Path runs;

    @TempDir
    Path workload;

    @Test
    void takesTheDesignOfTheRunFromItsRunId() {
        assertEquals("design=grid,config=W4", FreshnessTool.configuration(runs.resolve(RUN_ID)));
        assertThrows(IllegalArgumentException.class, () -> FreshnessTool.configuration(runs.resolve("20261209-101500-design-comparison-3f2a9c1")));
    }

    @Test
    void keepsMeasuringAfterABookTheDeploymentDidNotAnswerForAndThenFails() throws IOException {
        writeWorkload();
        Path run = Files.createDirectories(runs.resolve(RUN_ID));
        FreshnessProbeTest.StubCluster cluster = new FreshnessProbeTest.StubCluster(1, Map.of(FreshnessProbeTest.FIRST, 1)) {
            private int asked;

            @Override
            public List<Backend> workers() {
                if (++asked == 2) {
                    throw new IllegalStateException("GET /control/workers did not answer 200");
                }
                return List.of(FreshnessProbeTest.FIRST);
            }
        };
        FreshnessProbe probe = new FreshnessProbe(cluster, Clock.systemUTC(), Duration.ofMillis(1), Duration.ofMillis(100));

        assertEquals(FreshnessTool.FAILED, FreshnessTool.measure(run, "design=grid,config=W4", workload, probe));

        List<String> csv = Files.readAllLines(run.resolve(FreshnessReport.FILE_NAME));
        assertEquals(BookTerms.BOOKS, csv.size());
        assertTrue(Files.readString(run.resolve("summary.csv")).contains("index_freshness_all"));
    }

    @Test
    void summarisesAnExistingRunAgain() throws IOException {
        Path run = Files.createDirectories(runs.resolve(RUN_ID));
        Files.write(run.resolve(FreshnessReport.FILE_NAME), List.of(FreshnessRow.HEADER,
                "1342,elizabeth,n1-w1,n1,2026-12-09T10:00:00Z,2026-12-09T10:00:00.120Z,120,visible"));

        assertEquals(FreshnessTool.DONE, FreshnessTool.run(List.of(run.toString())));

        assertTrue(Files.readString(run.resolve("summary.csv")).contains("index_freshness_all,\"design=grid,config=W4\",120.00"));
    }

    private void writeWorkload() throws IOException {
        List<Integer> tranche = IntStream.rangeClosed(1, BookTerms.BOOKS).boxed().toList();
        Files.write(workload.resolve(BookTerms.TRANCHE_2), tranche.stream().map(String::valueOf).toList());
        Files.createDirectories(workload.resolve(BookTerms.BOOK_TERMS).getParent());
        Files.writeString(workload.resolve(BookTerms.BOOK_TERMS), tranche.stream()
                .map(bookId -> "\"" + bookId + "\": {\"term\": \"term" + bookId + "\", \"books\": 3}")
                .collect(Collectors.joining(", ", "{", "}")));
    }
}
