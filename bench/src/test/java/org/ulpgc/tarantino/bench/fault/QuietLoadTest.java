package org.ulpgc.tarantino.bench.fault;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuietLoadTest {

    private static final Instant LOAD_START = Instant.parse("2026-12-09T10:00:00Z");
    private static final String HEADER = "scheduled_at,started_at,completed_at,path,kind,status,latency_us,request_id,worker,node,index_version,error_kind,probe";

    @TempDir
    Path run;

    @Test
    void holdsWhenTheWindowEndingOneClientTimeoutAgoHadOnlyAnswers() throws IOException {
        writeLive(answersEverySecond(60) + failure(59) + "2026-12-09T10:01:00.000Z,2026-12");

        assertEquals(Optional.empty(), new QuietLoad(run).unmetAt(LOAD_START.plusSeconds(61)));
    }

    @Test
    void failsWhileAFailureIsInsideTheWindow() throws IOException {
        writeLive(answersEverySecond(60) + failure(45));

        Optional<String> unmet = new QuietLoad(run).unmetAt(LOAD_START.plusSeconds(61));

        assertTrue(unmet.orElseThrow().startsWith("1 failed or timed-out requests"), unmet.toString());
    }

    @Test
    void failsUntilTheLoadCoversTheWholeWindow() throws IOException {
        writeLive(answersEverySecond(20));

        assertTrue(new QuietLoad(run).unmetAt(LOAD_START.plusSeconds(21)).orElseThrow().contains("does not cover"));
    }

    private void writeLive(String rows) throws IOException {
        Files.writeString(Files.createDirectories(run.resolve("load")).resolve("fault-load.csv"), HEADER + "\n" + rows);
    }

    private static String answersEverySecond(int seconds) {
        return IntStream.range(0, seconds)
                .mapToObj(second -> row(LOAD_START.plusSeconds(second), "200", ""))
                .collect(Collectors.joining());
    }

    private static String failure(int second) {
        return row(LOAD_START.plusSeconds(second).plusMillis(500), "503", "http_error");
    }

    private static String row(Instant scheduledAt, String status, String errorKind) {
        return String.join(",", List.of(scheduledAt.toString(), scheduledAt.toString(), scheduledAt.toString(), "/documents/love",
                "query", status, "1000", "request", "n1-w1", "n1", "g1-b28-3f2a9c1e", errorKind, "")) + "\n";
    }
}
