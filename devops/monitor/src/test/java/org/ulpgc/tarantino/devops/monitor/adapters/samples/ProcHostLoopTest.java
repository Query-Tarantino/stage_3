package org.ulpgc.tarantino.devops.monitor.adapters.samples;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProcHostLoopTest {

    private static final Duration TWO_READINGS = Duration.ofSeconds(5);

    @TempDir
    Path proc;

    private final List<String> lines = new CopyOnWriteArrayList<>();

    @Test
    void printsTheLinesOfTheShellLoopOfBenchRecordUntilInterrupted() throws Exception {
        Files.write(proc.resolve("stat"), List.of("cpu  10 0 5 100 2 0 0 0 0 0", "cpu0 5 0 2 50 1 0 0 0 0 0", "intr 1"));
        Files.write(proc.resolve("meminfo"), List.of("MemTotal:       16000000 kB", "MemFree:         1000000 kB", "MemAvailable:    8000000 kB"));
        Files.createDirectories(proc.resolve("net"));
        Files.write(proc.resolve("net/dev"), List.of("Inter-|   Receive", "    lo: 10 1 0 0 0 0 0 0 10 1", "  eno1: 500 5 0 0 0 0 0 0 700 7",
                "eno10: 1 1 0 0 0 0 0 0 1 1"));

        Thread loop = Thread.ofVirtual().start(() -> new ProcHostLoop(proc, 8).print("eno1", lines::add));
        awaitTwoReadings();
        loop.interrupt();
        loop.join();

        assertEquals(List.of("8", "cpu  10 0 5 100 2 0 0 0 0 0", "MemTotal:       16000000 kB", "MemAvailable:    8000000 kB",
                "  eno1: 500 5 0 0 0 0 0 0 700 7", ProcHostLoop.END_OF_READING), lines.subList(0, 6));
        assertEquals(lines.subList(1, 6), lines.subList(6, 11));
    }

    private void awaitTwoReadings() throws InterruptedException {
        long deadline = System.nanoTime() + TWO_READINGS.toNanos();
        while (lines.stream().filter(ProcHostLoop.END_OF_READING::equals).count() < 2 && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
    }
}
