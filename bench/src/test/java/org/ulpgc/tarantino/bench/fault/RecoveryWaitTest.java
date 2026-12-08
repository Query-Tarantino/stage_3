package org.ulpgc.tarantino.bench.fault;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RecoveryWaitTest {

    private static final Instant RESTORED_AT = Instant.parse("2026-12-09T10:02:00Z");

    private final MovingClock clock = new MovingClock(RESTORED_AT);

    @Test
    void givesThePollAtWhichEveryPartHeldFirst() {
        Map<String, RecoveryCondition> conditions = new LinkedHashMap<>();
        conditions.put("load quiet", now -> now.isBefore(RESTORED_AT.plusSeconds(3)) ? Optional.of("failures") : Optional.empty());
        conditions.put("documents replicated", now -> now.isBefore(RESTORED_AT.plusSeconds(5)) ? Optional.of("1 book") : Optional.empty());

        Optional<Instant> recoveredAt = new RecoveryWait(conditions, clock, clock::advance).until(RESTORED_AT.plusSeconds(60));

        assertEquals(Optional.of(RESTORED_AT.plusSeconds(5)), recoveredAt);
    }

    @Test
    void givesUpAtTheDeadlineWhenAPartCannotBeRead() {
        Map<String, RecoveryCondition> conditions = Map.of("workers ready", now -> {
            throw new IllegalStateException("GET /index/status answered 503");
        });

        assertEquals(Optional.empty(), new RecoveryWait(conditions, clock, clock::advance).until(RESTORED_AT.plusSeconds(10)));
        assertEquals(RESTORED_AT.plusSeconds(10), clock.instant());
    }

    private static final class MovingClock extends Clock {

        private Instant now;

        MovingClock(Instant start) {
            this.now = start;
        }

        void advance(Duration pause) {
            now = now.plus(pause);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
