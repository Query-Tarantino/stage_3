package org.ulpgc.tarantino.bench.trace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HealthCsvReaderTest {

    @Test
    void readsOneObservationPerInstanceAndSkipsPollsWithoutOne(@TempDir Path runDirectory) throws IOException {
        Files.writeString(runDirectory.resolve("health.csv"), String.join("\n",
                "instant,worker_id,state,error_kind",
                "2026-12-10T10:00:00.000Z,n1-w1,passing,",
                "2026-12-10T10:00:00.000Z,n3-w1,critical,",
                "2026-12-10T10:00:00.200Z,,,",
                "2026-12-10T10:00:00.400Z,,,timeout",
                "2026-12-10T10:00:00.600Z,n4-w1,warning,") + "\n");

        List<HealthObservation> observations = HealthCsvReader.read(runDirectory);

        assertEquals(List.of("n1-w1", "n3-w1", "n4-w1"),
                observations.stream().map(observation -> observation.workerId().orElseThrow()).toList());
        assertEquals(List.of(HealthObservation.State.PASSING, HealthObservation.State.CRITICAL, HealthObservation.State.WARNING),
                observations.stream().map(HealthObservation::state).toList());
        assertEquals(Instant.parse("2026-12-10T10:00:00.600Z"), observations.getLast().instant());
        assertEquals(Optional.empty(), observations.getFirst().endpoint());
    }

    @Test
    void givesNothingForARunWithoutHealthCsv(@TempDir Path runDirectory) throws IOException {
        assertEquals(List.of(), HealthCsvReader.read(runDirectory));
    }
}
