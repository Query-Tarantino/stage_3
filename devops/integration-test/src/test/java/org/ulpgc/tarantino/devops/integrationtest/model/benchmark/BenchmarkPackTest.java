package org.ulpgc.tarantino.devops.integrationtest.model.benchmark;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BenchmarkPackTest {

    @Test
    void turnsEachPackIntoItsOperationAndArguments() {
        assertEquals(List.of("--only", "faults", "--design", "grid", "--dry-run"), BenchmarkPack.FAULTS.arguments(List.of("--design", "grid"), true));
        assertEquals(List.of("--only", "comparison"), BenchmarkPack.COMPARISON.arguments(List.of(), false));
        assertEquals(List.of("local"), BenchmarkPack.E2E.arguments(List.of("local"), true));
        assertEquals("integration-test.e2e", BenchmarkPack.named("e2e").orElseThrow().operation());
        assertTrue(BenchmarkPack.named("everything").isEmpty());
    }

    @Test
    void refusesADesignWhereThePackDoesNotTakeOne() {
        assertThrows(IllegalArgumentException.class, () -> BenchmarkPack.E2E.arguments(List.of(), false));
        assertThrows(IllegalArgumentException.class, () -> BenchmarkPack.E2E.arguments(List.of("both"), false));
        assertThrows(IllegalArgumentException.class, () -> BenchmarkPack.DESIGN_COMPARISON.arguments(List.of("--design", "local"), false));
    }

    @Test
    void namesTheDesignsItWouldRun() {
        assertEquals(List.of("local", "grid"), BenchmarkPack.BEHAVIOUR.designs(List.of()));
        assertEquals(List.of("grid"), BenchmarkPack.BEHAVIOUR.designs(List.of("--design", "grid")));
        assertEquals(List.of("local"), BenchmarkPack.E2E.designs(List.of("local")));
    }
}
