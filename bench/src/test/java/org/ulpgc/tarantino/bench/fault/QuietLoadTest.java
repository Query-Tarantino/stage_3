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
    private static final Instant POLLED_AT = LOAD_START.plusSeconds(70);
    private static final String HEADER =
            "sequence,scheduled_at,started_at,completed_at,path,kind,status,latency_us,request_id,worker,node,index_version,error_kind,probe";

    @TempDir
    Path run;

    @Test
    void holdsWhenEveryRequestOfTheWindowWasAnswered() throws IOException {
        writeLive(answers(1, 60) + "61,2026-12-09T10:01:00.000Z,2026-12");

        assertEquals(Optional.empty(), new QuietLoad(run).unmetAt(POLLED_AT));
    }

    @Test
    void failsWhileAFailureIsInsideTheWindow() throws IOException {
        writeLive(answers(1, 45) + failure(46) + answers(47, 60));

        Optional<String> unmet = new QuietLoad(run).unmetAt(POLLED_AT);

        assertTrue(unmet.orElseThrow().startsWith("1 failed or timed-out requests"), unmet.toString());
    }

    @Test
    void endsTheWindowBeforeARequestStillInFlight() throws IOException {
        writeLive(answers(1, 40) + answers(42, 60));

        assertEquals(Optional.empty(), new QuietLoad(run).unmetAt(POLLED_AT));
        writeLive(answers(1, 40) + answers(42, 60) + failure(41));
        assertTrue(new QuietLoad(run).unmetAt(POLLED_AT).orElseThrow().startsWith("1 failed or timed-out requests"));
    }

    @Test
    void failsUntilTheLoadCoversTheWholeWindow() throws IOException {
        writeLive(answers(1, 20));

        assertTrue(new QuietLoad(run).unmetAt(POLLED_AT).orElseThrow().contains("does not cover"));
    }

    private void writeLive(String rows) throws IOException {
        Files.writeString(Files.createDirectories(run.resolve("load")).resolve("fault-load.csv"), HEADER + "\n" + rows);
    }

    private static String answers(int firstSequence, int lastSequence) {
        return IntStream.rangeClosed(firstSequence, lastSequence)
                .mapToObj(sequence -> row(sequence, "200", ""))
                .collect(Collectors.joining());
    }

    private static String failure(int sequence) {
        return row(sequence, "503", "http_error");
    }

    private static String row(int sequence, String status, String errorKind) {
        String scheduledAt = LOAD_START.plusSeconds(sequence - 1).toString();
        return String.join(",", List.of(String.valueOf(sequence), scheduledAt, scheduledAt, scheduledAt, "/documents/love",
                "query", status, "1000", "request", "n1-w1", "n1", "g1-b28-3f2a9c1e", errorKind, "")) + "\n";
    }
}
