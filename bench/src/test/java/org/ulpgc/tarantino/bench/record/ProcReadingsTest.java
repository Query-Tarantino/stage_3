package org.ulpgc.tarantino.bench.record;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProcReadingsTest {

    private static final Instant FIRST = Instant.parse("2026-12-09T10:00:00Z");
    private static final Instant SECOND = FIRST.plusSeconds(1);

    @Test
    void givesTheBusyShareOfEveryCoreTheMemoryInUseAndTheInterfaceCounters() {
        ProcReadings readings = new ProcReadings();
        readings.read("4", FIRST);

        assertEquals(Optional.empty(), read(readings, reading(1000, 500, 0, 0), FIRST));
        NodeHostSample sample = read(readings, reading(1080, 520, 20_000_000L, 3_000L), SECOND).orElseThrow();

        assertEquals(new NodeHostSample(SECOND, 320.0, (8_000_000L - 6_000_000L) * 1024, 20_000_000L, 3_000L), sample);
        assertEquals("2026-12-09T10:00:01Z,320.00,2048000000,20000000,3000", sample.csvRow());
    }

    private static Optional<NodeHostSample> read(ProcReadings readings, List<String> lines, Instant at) {
        return lines.stream().map(line -> readings.read(line, at)).flatMap(Optional::stream).reduce((first, last) -> last);
    }

    private static List<String> reading(long busy, long idle, long received, long sent) {
        return List.of("cpu  " + busy + " 0 0 " + idle + " 0 0 0 0 0 0",
                "MemTotal:        8000000 kB",
                "MemAvailable:    6000000 kB",
                "  eno1: " + received + " 10 0 0 0 0 0 0 " + sent + " 5 0 0 0 0 0 0",
                ProcReadings.END_OF_READING);
    }
}
