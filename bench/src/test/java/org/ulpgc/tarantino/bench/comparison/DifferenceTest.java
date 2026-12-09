package org.ulpgc.tarantino.bench.comparison;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DifferenceTest {

    private static final double TOLERANCE = 0.001;

    @Test
    void givesTheWelchHalfWidthOfTheDifferenceOfTheMeans() {
        Difference difference = Difference.of(List.of(10.0, 12.0, 14.0), List.of(20.0, 22.0, 24.0));

        assertEquals(10.0, difference.difference(), TOLERANCE);
        assertEquals(2.776445 * Math.sqrt(8.0 / 3), difference.ci95().orElseThrow(), TOLERANCE);
        assertEquals(Difference.DIFFER, difference.verdict());
    }

    @Test
    void aDifferenceInsideItsIntervalIsInconclusive() {
        assertEquals(Difference.INCONCLUSIVE, Difference.of(List.of(10.0, 20.0, 30.0), List.of(12.0, 22.0, 32.0)).verdict());
    }

    @Test
    void oneRepetitionGivesNoIntervalAndNoVerdict() {
        Difference difference = Difference.of(List.of(10.0), List.of(50.0, 52.0));

        assertEquals(Optional.empty(), difference.ci95());
        assertEquals(Difference.INCONCLUSIVE, difference.verdict());
    }
}
