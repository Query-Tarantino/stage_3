package org.ulpgc.tarantino.bench.manifest;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClockOffsetTest {

    private static final Instant START = Instant.parse("2026-12-09T10:00:00Z");

    @Test
    void keepsTheAnswerWithTheShortestRoundTripAndSubtractsItsMidpoint() {
        Clock operator = clockReading(0, 40, 100, 110, 200, 230, 300, 350, 400, 480);
        Deque<Instant> nodeAnswers = new ArrayDeque<>(List.of(at(30), at(112), at(222), at(330), at(450)));

        ClockOffset offset = ClockOffset.measure(operator, nodeAnswers::removeFirst);

        assertEquals(new ClockOffset(7.0, 10.0), offset);
    }

    @Test
    void givesANegativeOffsetToANodeWhoseClockIsBehind() {
        Clock operator = clockReading(0, 10, 20, 30, 40, 50, 60, 70, 80, 90);
        Deque<Instant> nodeAnswers = new ArrayDeque<>(List.of(at(-995), at(-975), at(-955), at(-935), at(-915)));

        assertEquals(new ClockOffset(-1000.0, 10.0), ClockOffset.measure(operator, nodeAnswers::removeFirst));
    }

    private static Instant at(long millis) {
        return START.plusMillis(millis);
    }

    private static Clock clockReading(long... millis) {
        Deque<Instant> readings = LongStream.of(millis).mapToObj(ClockOffsetTest::at).collect(Collectors.toCollection(ArrayDeque::new));
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return readings.removeFirst();
            }
        };
    }
}
