package org.ulpgc.tarantino.bench.trace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClockAdjustmentTest {

    private static final Instant BASE = Instant.parse("2026-11-21T10:12:00.500Z");

    @Test
    void convertsZeroPositiveAndNegativeOffsetsAccurately() {
        ClockAdjustment adjustment = ClockAdjustment.of(Map.of(
                "n1", Duration.ZERO,
                "n2", Duration.ofMillis(125),
                "n3", Duration.ofMillis(-80)));

        assertEquals(BASE, adjustment.toOperatorTime("n1", BASE));
        assertEquals(Instant.parse("2026-11-21T10:12:00.375Z"), adjustment.toOperatorTime("n2", BASE));
        assertEquals(Instant.parse("2026-11-21T10:12:00.580Z"), adjustment.toOperatorTime("n3", BASE));
        assertEquals(Instant.parse("2026-11-21T10:12:00.375Z"), adjustment.requireOperatorTime("n2", BASE));
        assertEquals(Optional.of(Duration.ofMillis(-80)), adjustment.offsetOf("n3"));
    }

    @Test
    void supportsExactAndFractionalMillisecondOffsetsAcrossMultipleNodes() {
        ClockAdjustment adjustment = ClockAdjustment.ofMillis(Map.of(
                "n1", 0.0,
                "n2", 15.25,
                "n3", -4.75));

        assertEquals(Duration.ZERO, adjustment.offsetOf("n1").orElseThrow());
        assertEquals(Duration.ofNanos(15_250_000L), adjustment.offsetOf("n2").orElseThrow());
        assertEquals(Duration.ofNanos(-4_750_000L), adjustment.offsetOf("n3").orElseThrow());

        assertEquals(BASE.minusNanos(15_250_000L), adjustment.toOperatorTime("n2", BASE));
        assertEquals(BASE.plusNanos(4_750_000L), adjustment.toOperatorTime("n3", BASE));
    }

    @Test
    void handlesMissingAndUnknownNodesExplicitly() {
        ClockAdjustment adjustment = ClockAdjustment.of(Map.of("n1", Duration.ofMillis(50)));

        assertTrue(adjustment.hasOffset("n1"));
        assertFalse(adjustment.hasOffset("n4"));
        assertFalse(adjustment.hasOffset("unknown-node"));
        assertEquals(Optional.empty(), adjustment.offsetOf("n4"));

        assertEquals(BASE, adjustment.toOperatorTime("n4", BASE));
        assertEquals(BASE, adjustment.toOperatorTime("unknown-node", BASE));
        assertThrows(IllegalArgumentException.class, () -> adjustment.requireOperatorTime("n4", BASE));
        assertThrows(IllegalArgumentException.class, () -> ClockAdjustment.empty().requireOperatorTime("n1", BASE));
    }

    @Test
    void enforcesImmutabilityAndValidatesNullAndInvalidInputs() {
        Map<String, Duration> mutable = new HashMap<>();
        mutable.put("n1", Duration.ofMillis(10));
        ClockAdjustment adjustment = ClockAdjustment.of(mutable);

        mutable.put("n1", Duration.ofMillis(999));
        mutable.put("n2", Duration.ofMillis(20));

        assertEquals(Optional.of(Duration.ofMillis(10)), adjustment.offsetOf("n1"));
        assertFalse(adjustment.hasOffset("n2"));
        assertThrows(UnsupportedOperationException.class, () -> adjustment.offsets().put("n3", Duration.ZERO));

        assertThrows(NullPointerException.class, () -> ClockAdjustment.of(null));
        assertThrows(NullPointerException.class, () -> ClockAdjustment.ofMillis(null));
        assertThrows(NullPointerException.class, () -> adjustment.toOperatorTime(null, BASE));
        assertThrows(IllegalArgumentException.class, () -> adjustment.toOperatorTime("   ", BASE));
        assertThrows(NullPointerException.class, () -> adjustment.toOperatorTime("n1", null));
        assertThrows(NullPointerException.class, () -> adjustment.offsetOf(null));
        assertThrows(IllegalArgumentException.class, () -> adjustment.offsetOf(""));

        Map<String, Duration> nullValue = new HashMap<>();
        nullValue.put("n1", null);
        assertThrows(NullPointerException.class, () -> ClockAdjustment.of(nullValue));

        assertThrows(IllegalArgumentException.class, () -> ClockAdjustment.ofMillis(Map.of("n1", Double.NaN)));
        assertThrows(IllegalArgumentException.class, () -> ClockAdjustment.ofMillis(Map.of("n1", Double.POSITIVE_INFINITY)));
    }

    @Test
    void readsManifestOffsetsTolerantlyForBothDevAndPr34FormatsWithoutSelectingPolicy(@TempDir Path tempDir)
            throws IOException {
        Path devManifest = tempDir.resolve("manifest-dev.json");
        Files.writeString(devManifest, """
                {
                  "run_id": "20261201-120000-routing-trace-local-abc1234",
                  "nodes": [
                    { "name": "n1", "address": "10.0.0.11" },
                    { "name": "n2", "address": "10.0.0.12" }
                  ]
                }
                """);

        Map<String, ClockAdjustment.NodeManifestOffsets> devOffsets = ClockAdjustment.readManifestOffsets(devManifest);
        assertEquals(2, devOffsets.size());
        assertEquals(Optional.empty(), devOffsets.get("n1").atStart());
        assertEquals(Optional.empty(), devOffsets.get("n1").atEnd());
        assertEquals(Optional.empty(), devOffsets.get("n2").atStart());
        assertEquals(Optional.empty(), devOffsets.get("n2").atEnd());

        Path pr34Manifest = tempDir.resolve("manifest-pr34.json");
        Files.writeString(pr34Manifest, """
                {
                  "run_id": "20261201-120000-routing-trace-grid-abc1234",
                  "nodes": [
                    {
                      "name": "n1",
                      "address": "10.0.0.11",
                      "clock_offset_at_start": { "offset_ms": 12.5, "round_trip_ms": 0.4 },
                      "clock_offset_at_end": { "offset_ms": 14.0, "round_trip_ms": 0.5 }
                    },
                    {
                      "name": "n3",
                      "address": "10.0.0.13",
                      "clockOffsetAtStart": { "offsetMs": -7.25, "roundTripMs": 0.6 },
                      "clockOffsetAtEnd": null
                    }
                  ]
                }
                """);

        Map<String, ClockAdjustment.NodeManifestOffsets> pr34Offsets = ClockAdjustment.readManifestOffsets(pr34Manifest);
        assertEquals(Optional.of(Duration.ofNanos(12_500_000L)), pr34Offsets.get("n1").atStart());
        assertEquals(Optional.of(Duration.ofNanos(14_000_000L)), pr34Offsets.get("n1").atEnd());
        assertEquals(Optional.of(Duration.ofNanos(-7_250_000L)), pr34Offsets.get("n3").atStart());
        assertEquals(Optional.empty(), pr34Offsets.get("n3").atEnd());
    }

    @Test
    void resolvesStartOffsetAsPrimaryEndOnlyAsFallbackAndComputesDriftWithoutInterpolation(@TempDir Path tempDir)
            throws IOException {
        Path manifest = tempDir.resolve("manifest-policy.json");
        Files.writeString(manifest, """
                {
                  "run_id": "20261208-140000-routing-trace-grid-ce42911",
                  "nodes": [
                    {
                      "name": "n1",
                      "clock_offset_at_start": { "offset_ms": 12.5 },
                      "clock_offset_at_end": { "offset_ms": 15.0 }
                    },
                    {
                      "name": "n2",
                      "clock_offset_at_start": { "offset_ms": 5.0 },
                      "clock_offset_at_end": { "offset_ms": 3.5 }
                    },
                    {
                      "name": "n3",
                      "clock_offset_at_start": { "offset_ms": -4.0 }
                    },
                    {
                      "name": "n4",
                      "clock_offset_at_end": { "offset_ms": 9.0 }
                    },
                    {
                      "name": "n5"
                    }
                  ]
                }
                """);

        ClockAdjustment.ManifestClockResolution resolved = ClockAdjustment.fromManifest(manifest);

        assertEquals(Optional.of(Duration.ofNanos(12_500_000L)), resolved.adjustment().offsetOf("n1"));
        assertEquals(Optional.of(Duration.ofNanos(5_000_000L)), resolved.adjustment().offsetOf("n2"));
        assertEquals(Optional.of(Duration.ofNanos(-4_000_000L)), resolved.adjustment().offsetOf("n3"));
        assertEquals(Optional.of(Duration.ofNanos(9_000_000L)), resolved.adjustment().offsetOf("n4"));
        assertEquals(Optional.empty(), resolved.adjustment().offsetOf("n5"));

        assertEquals(Optional.of(Duration.ofNanos(2_500_000L)), resolved.driftOf("n1"));
        assertEquals(Optional.of(Duration.ofNanos(-1_500_000L)), resolved.driftOf("n2"));
        assertEquals(Optional.empty(), resolved.driftOf("n3"));
        assertEquals(Optional.empty(), resolved.driftOf("n4"));
        assertEquals(Optional.empty(), resolved.driftOf("n5"));
        assertEquals(java.util.Set.of("n4"), resolved.endOffsetFallbackNodes());

        assertEquals(BASE.minusNanos(12_500_000L), resolved.adjustment().toOperatorTime("n1", BASE));
        assertThrows(UnsupportedOperationException.class, () -> resolved.driftsByNode().put("n5", Duration.ZERO));
        assertThrows(UnsupportedOperationException.class, () -> resolved.endOffsetFallbackNodes().add("n1"));
    }
}
