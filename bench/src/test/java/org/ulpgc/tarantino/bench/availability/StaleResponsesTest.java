package org.ulpgc.tarantino.bench.availability;


import org.ulpgc.tarantino.bench.logs.WorkerTransition;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.bench.coordination.TransitionLine;
import org.ulpgc.tarantino.bench.fault.LoadRequest;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StaleResponsesTest {

    private static final Duration READY_MAX_LAG = Duration.ofSeconds(10);
    private static final StaleResponses STALE = new StaleResponses(List.of(
            published(1, "10:00:00"), published(1, "10:00:05"), published(1, "10:00:20"), published(2, "10:00:40")), READY_MAX_LAG);

    @Test
    void acceptsAnAnswerMissingOnlyBatchesPublishedWithinTheLag() {
        assertFalse(STALE.test(answer("10:00:16", "g1-b2-3f2a9c1e", 200)));
        assertFalse(STALE.test(answer("10:00:25", "g1-b2-3f2a9c1e", 200)));
    }

    @Test
    void flagsAnAnswerMissingABatchPublishedBeforeTheLag() {
        assertTrue(STALE.test(answer("10:00:16", "g1-b1-3f2a9c1e", 200)));
        assertTrue(STALE.test(answer("10:00:31", "g1-b2-3f2a9c1e", 200)));
    }

    @Test
    void flagsAnAnswerOfAnOlderGeneration() {
        assertTrue(STALE.test(answer("10:00:55", "g1-b3-3f2a9c1e", 200)));
    }

    @Test
    void neverFlagsAFailedRequestOrOneSentBeforeAnyPublication() {
        assertFalse(STALE.test(answer("10:00:55", "", 503)));
        assertFalse(STALE.test(answer("10:00:03", "g1-b0-e3b0c442", 200)));
    }

    private static WorkerTransition published(int generation, String time) {
        Instant at = at(time);
        return new WorkerTransition(new TransitionLine(TransitionLine.BATCH, "batch-" + time, "WRITING", "PUBLISHED", null, generation, null, at),
                "n2-w1", "n2", at);
    }

    private static LoadRequest answer(String sent, String indexVersion, int status) {
        return new LoadRequest(1, at(sent), Optional.of(at(sent)), OptionalInt.of(status), OptionalLong.of(1000), "request-" + sent,
                "n1-w1", "n1", indexVersion, "", "");
    }

    private static Instant at(String time) {
        return Instant.parse("2026-12-09T" + time + "Z");
    }
}
