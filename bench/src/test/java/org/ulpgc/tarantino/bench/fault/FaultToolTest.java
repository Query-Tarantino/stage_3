package org.ulpgc.tarantino.bench.fault;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class FaultToolTest {

    private static final Instant FAILED_AT = Instant.parse("2026-12-09T10:00:00Z");
    private static final Instant RESTORED_AT = FAILED_AT.plusSeconds(60);
    private static final Instant RECOVERED_AT = RESTORED_AT.plusSeconds(45);

    @TempDir
    Path run;

    @Test
    void recordsTheRowAndEachInstantInOrder() {
        assertEquals(0, fault(FAILED_AT, "start", "F2-two-nodes", "grid", "W4", "stop", "no", "n3", "n4"));
        assertEquals(new FaultRun("F2-two-nodes", "grid", "W4", List.of("n3", "n4"), "stop", false, null, null, null), FaultRun.read(run));

        assertEquals(0, fault(FAILED_AT, "failed"));
        assertEquals(0, fault(RESTORED_AT, "restored"));
        assertEquals(0, fault(RECOVERED_AT, "recovered"));

        FaultRun recorded = FaultRun.read(run);
        assertEquals(List.of(FAILED_AT, RESTORED_AT, RECOVERED_AT), List.of(recorded.failedAt(), recorded.restoredAt(), recorded.recoveredAt()));
    }

    @Test
    void recordsAProcessKilledOnALiveNodeAsItsOwnKindOfFailure() {
        assertEquals(0, fault(FAILED_AT, "start", "P1-worker-process", "local", "W4", "process", "yes", "n3"));
        assertEquals("process", FaultRun.read(run).failureKind());
    }

    @Test
    void refusesAnInstantOutOfOrderOrTwice() {
        fault(FAILED_AT, "start", "F1-one-node", "local", "W4", "stop", "yes", "n3");

        assertEquals(1, fault(RESTORED_AT, "restored"));
        assertEquals(0, fault(FAILED_AT, "failed"));
        assertEquals(1, fault(RESTORED_AT, "failed"));
        assertEquals(FAILED_AT, FaultRun.read(run).failedAt());
        assertEquals(1, fault(FAILED_AT, "start", "F1-one-node", "local", "W4", "stop", "yes", "n3"));
    }

    @Test
    void leavesTheRecoveryInstantEmptyWhenTheConditionNeverHeld() {
        fault(FAILED_AT, "start", "F2-two-nodes", "grid", "W4", "stop", "no", "n3", "n4");
        fault(FAILED_AT, "failed");
        fault(RESTORED_AT, "restored");

        assertEquals(1, fault(RECOVERED_AT, (runDirectory, restoredAt) -> Optional.empty(), "recovered"));

        assertNull(FaultRun.read(run).recoveredAt());
    }

    @Test
    void stopsARunWhoseBaselineNeverHeldAndWritesNothing() {
        fault(FAILED_AT, "start", "F1-one-node", "local", "W4", "stop", "yes", "n3");

        assertEquals(0, fault(FAILED_AT, start -> true, "baseline"));
        assertEquals(1, fault(FAILED_AT, start -> false, "baseline"));
        assertNull(FaultRun.read(run).failedAt());
    }

    @Test
    void refusesAnUnknownDesignOrFailureKind() {
        assertEquals(2, fault(FAILED_AT, "start", "F1-one-node", "hazelcast", "W4", "stop", "yes", "n3"));
        assertEquals(2, fault(FAILED_AT, "start", "F1-one-node", "local", "W4", "crash", "yes", "n3"));
        assertEquals(2, fault(FAILED_AT, "start", "F1-one-node", "local", "W4", "stop", "yes"));
    }

    private int fault(Instant now, String... args) {
        return fault(now, (runDirectory, restoredAt) -> Optional.of(now), args);
    }

    private int fault(Instant now, Recovery recovery, String... args) {
        return fault(now, recovery, start -> true, args);
    }

    private int fault(Instant now, Baseline baseline, String... args) {
        return fault(now, (runDirectory, restoredAt) -> Optional.of(now), baseline, args);
    }

    private int fault(Instant now, Recovery recovery, Baseline baseline, String... args) {
        return FaultTool.run(Stream.concat(Stream.of(run.toString()), Stream.of(args)).toList(), Clock.fixed(now, ZoneOffset.UTC),
                recovery, baseline);
    }
}
