package org.ulpgc.tarantino.bench.trace;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable per-node clock-offset map for converting node timestamps to the operator machine's clock (SPEC §9).
 *
 * <p>By contract (SPEC §9), {@code offset = node_clock - operator_clock}, so converting a node instant to the operator
 * clock subtracts the node's offset: {@code operator_time = node_time - offset}. A positive offset means the node clock
 * is ahead of the operator clock; a negative offset means the node clock is behind it.</p>
 *
 * <p>When a node has no recorded offset, {@link #toOperatorTime(String, Instant)} applies {@link Duration#ZERO} (leaves
 * the instant unchanged), while {@link #requireOperatorTime(String, Instant)} fails fast. Callers can inspect offset
 * availability explicitly via {@link #offsetOf(String)} or {@link #hasOffset(String)}.</p>
 *
 * <p>{@link #fromManifest(Path)} applies the agreed run clock policy: {@code clockOffsetAtStart} shifts all instants of
 * the run, {@code clockOffsetAtEnd} is used as a fallback only when a node lacks a start offset, offsets are never
 * interpolated, and {@code drift = clockOffsetAtEnd - clockOffsetAtStart} is reported when both offsets exist.</p>
 */
public final class ClockAdjustment {

    private static final BigDecimal NANOS_PER_MILLI = BigDecimal.valueOf(1_000_000L);
    private static final ClockAdjustment EMPTY = new ClockAdjustment(Map.of());

    private final Map<String, Duration> offsetsByNode;

    private ClockAdjustment(Map<String, Duration> offsetsByNode) {
        this.offsetsByNode = offsetsByNode;
    }

    /** Raw clock offsets recorded in {@code manifest.json} for one node (PR #34 format, optional on {@code dev}). */
    public record NodeManifestOffsets(Optional<Duration> atStart, Optional<Duration> atEnd) {

        public NodeManifestOffsets {
            Objects.requireNonNull(atStart, "atStart must not be null");
            Objects.requireNonNull(atEnd, "atEnd must not be null");
        }

        /** {@code atEnd - atStart} when both offsets exist, representing clock drift over the run without interpolation. */
        public Optional<Duration> drift() {
            if (atStart.isEmpty() || atEnd.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(atEnd.get().minus(atStart.get()));
        }
    }

    /**
     * Resolved manifest clock policy: the {@link ClockAdjustment} applied across the run ({@code atStart}, or
     * {@code atEnd} only when {@code atStart} is absent), per-node {@code drift = atEnd - atStart} for reporting, and
     * the set of nodes that fell back to {@code atEnd}.
     */
    public record ManifestClockResolution(
            ClockAdjustment adjustment,
            Map<String, Duration> driftsByNode,
            Set<String> endOffsetFallbackNodes) {

        public ManifestClockResolution {
            Objects.requireNonNull(adjustment, "adjustment must not be null");
            Objects.requireNonNull(driftsByNode, "driftsByNode must not be null");
            Objects.requireNonNull(endOffsetFallbackNodes, "endOffsetFallbackNodes must not be null");
            driftsByNode = Collections.unmodifiableMap(new LinkedHashMap<>(driftsByNode));
            endOffsetFallbackNodes = Collections.unmodifiableSet(new LinkedHashSet<>(endOffsetFallbackNodes));
        }

        /** Returns {@code atEnd - atStart} for {@code node} when both offsets were recorded. */
        public Optional<Duration> driftOf(String node) {
            return Optional.ofNullable(driftsByNode.get(validateNode(node)));
        }
    }

    /** Returns an empty {@link ClockAdjustment} with no node offsets. */
    public static ClockAdjustment empty() {
        return EMPTY;
    }

    /** Creates an immutable {@link ClockAdjustment} from explicit {@link Duration} offsets keyed by node name. */
    public static ClockAdjustment of(Map<String, Duration> offsetsByNode) {
        Objects.requireNonNull(offsetsByNode, "offsetsByNode must not be null");
        Map<String, Duration> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Duration> entry : offsetsByNode.entrySet()) {
            String node = validateNode(entry.getKey());
            Duration offset = Objects.requireNonNull(entry.getValue(), "offset for node " + node + " must not be null");
            copy.put(node, offset);
        }
        return new ClockAdjustment(Collections.unmodifiableMap(copy));
    }

    /**
     * Creates an immutable {@link ClockAdjustment} from explicit millisecond offsets keyed by node name.
     * Supports integer and fractional millisecond offsets with nanosecond precision.
     */
    public static ClockAdjustment ofMillis(Map<String, Double> offsetMillisByNode) {
        Objects.requireNonNull(offsetMillisByNode, "offsetMillisByNode must not be null");
        Map<String, Duration> converted = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : offsetMillisByNode.entrySet()) {
            String node = validateNode(entry.getKey());
            Double millis = Objects.requireNonNull(entry.getValue(), "offsetMs for node " + node + " must not be null");
            converted.put(node, millisToDuration(millis, node));
        }
        return new ClockAdjustment(Collections.unmodifiableMap(converted));
    }

    /**
     * Reads raw {@code clockOffsetAtStart.offsetMs} and {@code clockOffsetAtEnd.offsetMs} entries from
     * {@code manifest.json} without coupling to {@code NodeManifest} and without inventing a start/end selection rule.
     * Nodes without clock-offset fields (the pre-PR #34 manifest layout) yield empty optionals.
     */
    public static Map<String, NodeManifestOffsets> readManifestOffsets(Path manifestJson) throws IOException {
        return readManifestOffsets(manifestJson, new ObjectMapper());
    }

    /** Reads raw manifest clock offsets using an explicitly provided {@link ObjectMapper}. */
    public static Map<String, NodeManifestOffsets> readManifestOffsets(Path manifestJson, ObjectMapper mapper)
            throws IOException {
        Objects.requireNonNull(manifestJson, "manifestJson must not be null");
        Objects.requireNonNull(mapper, "mapper must not be null");
        JsonNode root = mapper.readTree(Files.readString(manifestJson));
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("manifest.json must contain a JSON object");
        }
        JsonNode nodes = root.get("nodes");
        if (nodes == null || nodes.isNull()) {
            return Map.of();
        }
        if (!nodes.isArray()) {
            throw new IllegalArgumentException("manifest.json field 'nodes' must be an array");
        }
        Map<String, NodeManifestOffsets> result = new LinkedHashMap<>();
        for (JsonNode nodeEntry : nodes) {
            JsonNode nameNode = nodeEntry.get("name");
            if (nameNode == null || !nameNode.isTextual() || nameNode.asText().isBlank()) {
                throw new IllegalArgumentException("manifest.json node entry is missing a valid 'name'");
            }
            String name = nameNode.asText();
            Optional<Duration> start = readOffsetNode(nodeEntry, "clockOffsetAtStart", "clock_offset_at_start", name);
            Optional<Duration> end = readOffsetNode(nodeEntry, "clockOffsetAtEnd", "clock_offset_at_end", name);
            result.put(name, new NodeManifestOffsets(start, end));
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * Resolves manifest clock offsets using {@code atStart} for all shifts, falling back to {@code atEnd} only for a
     * node without {@code atStart}, never interpolating, and computing {@code drift = atEnd - atStart} when both exist.
     */
    public static ManifestClockResolution fromManifest(Path manifestJson) throws IOException {
        return resolveManifestOffsets(readManifestOffsets(manifestJson));
    }

    /** Variant of {@link #fromManifest(Path)} using an explicitly provided {@link ObjectMapper}. */
    public static ManifestClockResolution fromManifest(Path manifestJson, ObjectMapper mapper) throws IOException {
        return resolveManifestOffsets(readManifestOffsets(manifestJson, mapper));
    }

    /** Applies the agreed start-offset and drift policy over pre-read {@link NodeManifestOffsets}. */
    public static ManifestClockResolution resolveManifestOffsets(Map<String, NodeManifestOffsets> rawOffsets) {
        Objects.requireNonNull(rawOffsets, "rawOffsets must not be null");
        Map<String, Duration> selected = new LinkedHashMap<>();
        Map<String, Duration> drifts = new LinkedHashMap<>();
        Set<String> fallbacks = new LinkedHashSet<>();
        for (Map.Entry<String, NodeManifestOffsets> entry : rawOffsets.entrySet()) {
            String node = validateNode(entry.getKey());
            NodeManifestOffsets offsets = Objects.requireNonNull(entry.getValue(), "offsets for node " + node + " must not be null");
            if (offsets.atStart().isPresent()) {
                selected.put(node, offsets.atStart().get());
                offsets.drift().ifPresent(drift -> drifts.put(node, drift));
            } else if (offsets.atEnd().isPresent()) {
                selected.put(node, offsets.atEnd().get());
                fallbacks.add(node);
            }
        }
        return new ManifestClockResolution(ClockAdjustment.of(selected), drifts, fallbacks);
    }

    /** Returns an unmodifiable view of all configured node offsets. */
    public Map<String, Duration> offsets() {
        return offsetsByNode;
    }

    /** {@code true} when an explicit offset is configured for {@code node}. */
    public boolean hasOffset(String node) {
        return offsetsByNode.containsKey(validateNode(node));
    }

    /** Returns the explicit offset configured for {@code node}, or empty when none is recorded. */
    public Optional<Duration> offsetOf(String node) {
        return Optional.ofNullable(offsetsByNode.get(validateNode(node)));
    }

    /**
     * Converts {@code nodeInstant} from {@code node}'s clock to the operator clock using
     * {@code nodeInstant.minus(offset)}. When {@code node} has no recorded offset, {@link Duration#ZERO} is used and
     * {@code nodeInstant} is returned unchanged.
     */
    public Instant toOperatorTime(String node, Instant nodeInstant) {
        String validNode = validateNode(node);
        Objects.requireNonNull(nodeInstant, "nodeInstant must not be null");
        Duration offset = offsetsByNode.getOrDefault(validNode, Duration.ZERO);
        return nodeInstant.minus(offset);
    }

    /**
     * Strict variant of {@link #toOperatorTime(String, Instant)} that rejects nodes without an explicit offset.
     */
    public Instant requireOperatorTime(String node, Instant nodeInstant) {
        String validNode = validateNode(node);
        Objects.requireNonNull(nodeInstant, "nodeInstant must not be null");
        Duration offset = offsetsByNode.get(validNode);
        if (offset == null) {
            throw new IllegalArgumentException("No clock offset configured for node: " + validNode);
        }
        return nodeInstant.minus(offset);
    }

    private static Optional<Duration> readOffsetNode(JsonNode nodeEntry, String camelKey, String snakeKey, String nodeName) {
        JsonNode offsetObj = nodeEntry.has(camelKey) ? nodeEntry.get(camelKey) : nodeEntry.get(snakeKey);
        if (offsetObj == null || offsetObj.isNull()) {
            return Optional.empty();
        }
        if (!offsetObj.isObject()) {
            throw new IllegalArgumentException("Clock offset for node " + nodeName + " must be a JSON object");
        }
        JsonNode msNode = offsetObj.has("offsetMs") ? offsetObj.get("offsetMs") : offsetObj.get("offset_ms");
        if (msNode == null || msNode.isNull()) {
            return Optional.empty();
        }
        if (!msNode.isNumber()) {
            throw new IllegalArgumentException("offsetMs for node " + nodeName + " must be numeric");
        }
        return Optional.of(decimalMillisToDuration(msNode.decimalValue()));
    }

    private static Duration millisToDuration(double millis, String node) {
        if (!Double.isFinite(millis)) {
            throw new IllegalArgumentException("offsetMs for node " + node + " must be finite: " + millis);
        }
        return decimalMillisToDuration(BigDecimal.valueOf(millis));
    }

    private static Duration decimalMillisToDuration(BigDecimal millis) {
        long nanos = millis.multiply(NANOS_PER_MILLI).setScale(0, RoundingMode.HALF_UP).longValueExact();
        return Duration.ofNanos(nanos);
    }

    private static String validateNode(String node) {
        Objects.requireNonNull(node, "node must not be null");
        if (node.isBlank()) {
            throw new IllegalArgumentException("node must not be blank");
        }
        return node;
    }
}
