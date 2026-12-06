package org.ulpgc.tarantino.bench.freshness;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FreshnessReportTest {

    private static final Instant UPDATE = Instant.parse("2026-12-09T10:00:00Z");
    private static final Backend FIRST = new Backend("n1-w1", "n1", URI.create("http://10.0.0.11:7000"));
    private static final Backend SECOND = new Backend("n2-w1", "n2", URI.create("http://10.0.0.12:7000"));
    private static final FreshnessBook PRIDE = new FreshnessBook(1342, "elizabeth");
    private static final FreshnessBook WAR = new FreshnessBook(2600, "bolkonsky");
    private static final List<FreshnessRow> ROWS = List.of(
            row(PRIDE, FIRST, -4),
            row(PRIDE, SECOND, 120),
            row(WAR, FIRST, 40),
            new FreshnessRow(WAR, SECOND, Optional.of(UPDATE), Optional.empty()));

    @TempDir
    Path run;

    @Test
    void poolsEveryBackendCountingANegativeDifferenceAsZero() {
        assertEquals(List.of(0L, 120L, 40L), FreshnessReport.perBackend(ROWS));
    }

    @Test
    void takesTheLastBackendOfEachBookEveryEligibleBackendShowed() {
        assertEquals(List.of(120L), FreshnessReport.perBook(ROWS));
        assertEquals(1, FreshnessReport.failures(ROWS));
    }

    @Test
    void keepsBothInstantsAndTheRawDifferenceOfEachBookAndBackend() throws IOException {
        FreshnessReport.write(run, "design=grid,config=W4", ROWS);

        List<String> csv = Files.readAllLines(run.resolve(FreshnessReport.FILE_NAME));
        assertEquals(FreshnessRow.HEADER, csv.getFirst());
        assertEquals("1342,elizabeth,n1-w1,n1,2026-12-09T10:00:00Z,2026-12-09T09:59:59.996Z,-4,visible", csv.get(1));
        assertEquals("2600,bolkonsky,n2-w1,n2,2026-12-09T10:00:00Z,,,not_visible", csv.get(4));
        String summary = Files.readString(run.resolve("summary.csv"));
        assertTrue(summary.contains("index_freshness,\"design=grid,config=W4\",53.33"));
        assertTrue(summary.contains("index_freshness_all,\"design=grid,config=W4\",120.00"));
        assertTrue(summary.contains("freshness_failures,\"design=grid,config=W4\",1.00"));
    }

    private static FreshnessRow row(FreshnessBook book, Backend backend, long millis) {
        return new FreshnessRow(book, backend, Optional.of(UPDATE), Optional.of(UPDATE.plusMillis(millis)));
    }
}
