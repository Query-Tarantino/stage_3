package org.ulpgc.tarantino.bench.held;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HeldWorkTest {

    private static final Instant HELD_AT = Instant.parse("2026-12-09T10:00:10Z");

    @TempDir
    Path run;

    @Test
    void readsBackTheHeldWorkItWrote() {
        HeldWork held = new HeldWork(HELD_AT, List.of("n3"),
                List.of(new HeldWork.HeldWorker("n3-w1", "n3", true, List.of("crawler"), List.of("crawler"), 2)),
                List.of(new HeldWork.HeldBook(1342, "n3-w1", "claim-1", HELD_AT)),
                List.of(new HeldWork.HeldBatch("batch-7", 1, "n3-w1", "claim-2", HELD_AT, List.of(11, 12))));
        held.writeTo(run);

        assertEquals(Optional.of(held), HeldWork.readFrom(run));
    }

    @Test
    void readsNothingFromARunWithoutHeldWork() {
        assertEquals(Optional.empty(), HeldWork.readFrom(run));
    }
}
