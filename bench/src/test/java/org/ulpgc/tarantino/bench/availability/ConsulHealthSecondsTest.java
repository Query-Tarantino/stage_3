package org.ulpgc.tarantino.bench.availability;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsulHealthSecondsTest {

    private static final Instant SECOND = Instant.parse("2026-12-09T10:00:00Z");

    @Test
    void takesTheLastPollThatBeganBeforeTheSecondEnds() {
        ConsulHealthSeconds health = ConsulHealthSeconds.of(List.of(ConsulHealthSeconds.HEADER,
                "2026-12-09T10:00:00.200Z,n1-w1,passing,",
                "2026-12-09T10:00:00.800Z,n1-w1,critical,",
                "2026-12-09T10:00:01.000Z,n1-w1,passing,"));

        assertEquals("n1-w1:critical", health.at(SECOND));
        assertEquals("n1-w1:passing", health.at(SECOND.plusSeconds(1)));
    }

    @Test
    void isEmptyBeforeTheFirstPoll() {
        ConsulHealthSeconds health = ConsulHealthSeconds.of(List.of("2026-12-09T10:00:00.200Z,n1-w1,passing,"));

        assertEquals("", health.at(SECOND.minusSeconds(1)));
    }

    @Test
    void readsAPollThatListedNoInstanceAsEmpty() {
        ConsulHealthSeconds health = ConsulHealthSeconds.of(List.of(
                "2026-12-09T10:00:00.200Z,n1-w1,passing,",
                "2026-12-09T10:00:00.400Z,,,"));

        assertFalse(health.isEmpty());
        assertEquals("", health.at(SECOND));
    }

    @Test
    void readsARowWithOnlyItsInstantAsAPollWithoutInstances() {
        ConsulHealthSeconds health = ConsulHealthSeconds.of(List.of(
                "2026-12-09T10:00:00.200Z,n1-w1,passing,",
                "2026-12-09T10:00:00.400Z"));

        assertFalse(health.isEmpty());
        assertEquals("", health.at(SECOND));
    }

    @Test
    void readsAPollConsulDidNotAnswerAsItsErrorKind() {
        ConsulHealthSeconds health = ConsulHealthSeconds.of(List.of(
                "2026-12-09T10:00:00.200Z,n1-w1,passing,",
                "2026-12-09T10:00:00.400Z,,,timeout"));

        assertEquals(ConsulHealthSeconds.UNANSWERED + "timeout", health.at(SECOND));
    }

    @Test
    void hasNoPollWithoutHealthCsv(@TempDir Path run) {
        ConsulHealthSeconds health = ConsulHealthSeconds.read(run);

        assertTrue(health.isEmpty());
        assertEquals("", health.at(SECOND));
    }
}
