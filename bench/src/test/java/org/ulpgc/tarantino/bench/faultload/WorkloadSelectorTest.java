package org.ulpgc.tarantino.bench.faultload;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkloadSelectorTest {

    private static final List<String> QUERIES = List.of(
            "/documents/love",
            "/documents/night",
            "/documents/time");
    private static final ProbeCatalog PROBES = ProbeCatalog.of(List.of(
            new ExpectedProbe("whale", 3, List.of(1, 2, 3)),
            new ExpectedProbe("zephyr", 4, List.of(4, 5, 6, 7))));

    @Test
    void maintainsExactFourToOneRatioDeterministicallyAcrossProlongedRuns() {
        WorkloadSelector selectorA = WorkloadSelector.queriesAndProbes(QUERIES, PROBES);
        WorkloadSelector selectorB = WorkloadSelector.queriesAndProbes(QUERIES, PROBES);
        assertTrue(selectorA.hasProbes());

        int normalCount = 0;
        int probeCount = 0;
        for (long seq = 1L; seq <= 100L; seq++) {
            WorkloadSelector.ScheduledRequest reqA = selectorA.select(seq);
            WorkloadSelector.ScheduledRequest reqB = selectorB.select(seq);
            assertEquals(reqA, reqB);
            if (seq % 5L == 0L) {
                assertTrue(reqA.isProbe());
                probeCount++;
            } else {
                assertFalse(reqA.isProbe());
                normalCount++;
            }
        }
        assertEquals(80, normalCount);
        assertEquals(20, probeCount);

        assertEquals("/documents/love", selectorA.select(1L).path());
        assertEquals("/documents/night", selectorA.select(2L).path());
        assertEquals("/documents/time", selectorA.select(3L).path());
        assertEquals("/documents/love", selectorA.select(4L).path());
        assertEquals("/documents/whale", selectorA.select(5L).path());
        assertEquals("/documents/night", selectorA.select(6L).path());
        assertEquals("/documents/zephyr", selectorA.select(10L).path());

        WorkloadSelector.ScheduledRequest largeProbe = selectorA.select(5_000_000_005L);
        assertTrue(largeProbe.isProbe());
        assertEquals("whale", largeProbe.probe().orElseThrow().query());

        WorkloadSelector.ScheduledRequest largeNormal = selectorA.select(5_000_000_006L);
        assertFalse(largeNormal.isProbe());
    }

    @Test
    void isThreadSafeUnderConcurrentSelectionAndRejectsInvalidInputs() throws Exception {
        WorkloadSelector selector = WorkloadSelector.queriesAndProbes(QUERIES, PROBES);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<WorkloadSelector.ScheduledRequest>> tasks = new ArrayList<>();
            for (long seq = 1L; seq <= 200L; seq++) {
                long sequenceNumber = seq;
                tasks.add(() -> selector.select(sequenceNumber));
            }
            List<Future<WorkloadSelector.ScheduledRequest>> futures = executor.invokeAll(tasks);
            for (int i = 0; i < futures.size(); i++) {
                assertEquals(selector.select(i + 1L), futures.get(i).get());
            }
        }

        assertThrows(IllegalArgumentException.class, () -> selector.select(0L));
        assertThrows(IllegalArgumentException.class, () -> selector.select(-5L));
        assertThrows(IllegalArgumentException.class, () -> WorkloadSelector.queriesOnly(List.of()));
        assertThrows(IllegalArgumentException.class, () -> WorkloadSelector.queriesAndProbes(List.of(), PROBES));
        assertThrows(IllegalArgumentException.class, () -> WorkloadSelector.queriesAndProbes(List.of("no-slash"), PROBES));
        assertThrows(NullPointerException.class, () -> WorkloadSelector.queriesAndProbes(QUERIES, null));
    }
}
