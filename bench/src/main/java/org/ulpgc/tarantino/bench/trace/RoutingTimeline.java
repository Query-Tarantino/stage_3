package org.ulpgc.tarantino.bench.trace;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Deterministic, operator-clock timeline of {@link GatewayRoutingEntry} observations normalized once via
 * {@link ClockAdjustment} (SPEC §12.3 and §12.4).
 *
 * <p>Input {@link GatewayRoutingEntry#at()} timestamps are in each gateway node's clock; {@link #of(List, ClockAdjustment)}
 * converts each entry to the operator clock once using {@code clockAdjustment.toOperatorTime(entry.gateway(), entry.at())}.
 * Entries from multiple gateways are preserved individually and ordered deterministically (including equal-timestamp
 * ties) without fabricating duplicate global transitions.</p>
 */
public final class RoutingTimeline {

    public static final String QUERY_READY_UPSTREAM = "query_ready";

    private static final Comparator<NormalizedEntry> DETERMINISTIC_ORDER = Comparator
            .comparing(NormalizedEntry::operatorInstant)
            .thenComparing(entry -> entry.entry().gateway())
            .thenComparing(entry -> entry.entry().upstream())
            .thenComparing(entry -> String.join(",", entry.entry().members()))
            .thenComparingInt(NormalizedEntry::sourceIndex);

    private final List<NormalizedEntry> entries;

    private RoutingTimeline(List<NormalizedEntry> entries) {
        this.entries = entries;
    }

    /** One routing entry paired with its operator-clock instant and original input sequence index. */
    public record NormalizedEntry(GatewayRoutingEntry entry, Instant operatorInstant, int sourceIndex) {

        public NormalizedEntry {
            Objects.requireNonNull(entry, "entry must not be null");
            Objects.requireNonNull(operatorInstant, "operatorInstant must not be null");
            if (sourceIndex < 0) {
                throw new IllegalArgumentException("sourceIndex must be non-negative: " + sourceIndex);
            }
        }

        /** {@code true} when {@code endpoint} is present in this routing entry's members. */
        public boolean containsMember(String endpoint) {
            return entry.containsMember(endpoint);
        }
    }

    /** Builds a {@link RoutingTimeline} normalizing every entry's timestamp once to the operator clock. */
    public static RoutingTimeline of(List<GatewayRoutingEntry> rawEntries, ClockAdjustment clockAdjustment) {
        Objects.requireNonNull(rawEntries, "rawEntries must not be null");
        Objects.requireNonNull(clockAdjustment, "clockAdjustment must not be null");
        List<NormalizedEntry> normalized = new ArrayList<>(rawEntries.size());
        for (int i = 0; i < rawEntries.size(); i++) {
            GatewayRoutingEntry entry = Objects.requireNonNull(rawEntries.get(i), "routing entry must not be null");
            Instant operatorInstant = clockAdjustment.toOperatorTime(entry.gateway(), entry.at());
            normalized.add(new NormalizedEntry(entry, operatorInstant, i));
        }
        normalized.sort(DETERMINISTIC_ORDER);
        return new RoutingTimeline(List.copyOf(normalized));
    }

    /** Builds an empty {@link RoutingTimeline}. */
    public static RoutingTimeline empty() {
        return new RoutingTimeline(List.of());
    }

    /** Returns all normalized routing entries in deterministic chronological order. */
    public List<NormalizedEntry> entries() {
        return entries;
    }

    /** Returns all normalized entries for {@link #QUERY_READY_UPSTREAM} in deterministic order. */
    public List<NormalizedEntry> queryReadyEntries() {
        return entries.stream()
                .filter(item -> QUERY_READY_UPSTREAM.equals(item.entry().upstream()))
                .toList();
    }

    /**
     * Resolves a {@code workerId} to its {@code host:port} endpoint using an explicit mapping. Never guesses or fabricates
     * endpoints when missing.
     */
    public static Optional<String> resolveEndpoint(String workerId, Map<String, String> workerEndpoints) {
        Objects.requireNonNull(workerId, "workerId must not be null");
        Objects.requireNonNull(workerEndpoints, "workerEndpoints must not be null");
        String endpoint = workerEndpoints.get(workerId);
        if (endpoint == null || endpoint.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(endpoint.strip());
    }

    /** Returns the earliest {@code query_ready} entry at or after {@code fromInclusive} containing {@code endpoint}. */
    public Optional<NormalizedEntry> firstContaining(String endpoint, Instant fromInclusive) {
        return firstContaining(endpoint, fromInclusive, null, null);
    }

    /**
     * Returns the earliest {@code query_ready} entry within {@code [fromInclusive, toInclusive]} containing
     * {@code endpoint}.
     */
    public Optional<NormalizedEntry> firstContaining(String endpoint, Instant fromInclusive, Instant toInclusive) {
        return firstContaining(endpoint, fromInclusive, toInclusive, null);
    }

    /**
     * Returns the earliest {@code query_ready} entry on {@code gateway} (or any gateway when {@code gateway} is
     * {@code null}) within {@code [fromInclusive, toInclusive]} containing {@code endpoint}.
     */
    public Optional<NormalizedEntry> firstContaining(
            String endpoint,
            Instant fromInclusive,
            Instant toInclusive,
            String gateway) {
        validateEndpointAndBounds(endpoint, fromInclusive, toInclusive);
        for (NormalizedEntry item : entries) {
            if (!matchesQueryReadyAndWindow(item, fromInclusive, toInclusive, gateway)) {
                continue;
            }
            if (item.containsMember(endpoint)) {
                return Optional.of(item);
            }
        }
        return Optional.empty();
    }

    /** Returns the earliest {@code query_ready} entry at or after {@code fromInclusive} not containing {@code endpoint}. */
    public Optional<NormalizedEntry> firstWithout(String endpoint, Instant fromInclusive) {
        return firstWithout(endpoint, fromInclusive, null, null);
    }

    /**
     * Returns the earliest {@code query_ready} entry within {@code [fromInclusive, toInclusive]} not containing
     * {@code endpoint}.
     */
    public Optional<NormalizedEntry> firstWithout(String endpoint, Instant fromInclusive, Instant toInclusive) {
        return firstWithout(endpoint, fromInclusive, toInclusive, null);
    }

    /**
     * Returns the earliest {@code query_ready} entry on {@code gateway} (or any gateway when {@code gateway} is
     * {@code null}) within {@code [fromInclusive, toInclusive]} not containing {@code endpoint}.
     */
    public Optional<NormalizedEntry> firstWithout(
            String endpoint,
            Instant fromInclusive,
            Instant toInclusive,
            String gateway) {
        validateEndpointAndBounds(endpoint, fromInclusive, toInclusive);
        for (NormalizedEntry item : entries) {
            if (!matchesQueryReadyAndWindow(item, fromInclusive, toInclusive, gateway)) {
                continue;
            }
            if (!item.containsMember(endpoint)) {
                return Optional.of(item);
            }
        }
        return Optional.empty();
    }

    /**
     * Returns whether {@code endpoint} is a member of {@code query_ready} on {@code gateway} at {@code instant}
     * according to the latest entry at or before {@code instant}, or empty when no prior entry exists for that gateway.
     */
    public Optional<Boolean> isMemberAt(String gateway, String endpoint, Instant instant) {
        Objects.requireNonNull(gateway, "gateway must not be null");
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        Objects.requireNonNull(instant, "instant must not be null");
        if (gateway.isBlank()) {
            throw new IllegalArgumentException("gateway must not be blank");
        }
        if (endpoint.isBlank()) {
            throw new IllegalArgumentException("endpoint must not be blank");
        }
        NormalizedEntry latest = null;
        for (NormalizedEntry item : entries) {
            if (!QUERY_READY_UPSTREAM.equals(item.entry().upstream())) {
                continue;
            }
            if (!gateway.equals(item.entry().gateway())) {
                continue;
            }
            if (item.operatorInstant().isAfter(instant)) {
                break;
            }
            latest = item;
        }
        return latest == null ? Optional.empty() : Optional.of(latest.containsMember(endpoint));
    }

    private static boolean matchesQueryReadyAndWindow(
            NormalizedEntry item,
            Instant fromInclusive,
            Instant toInclusive,
            String gateway) {
        if (!QUERY_READY_UPSTREAM.equals(item.entry().upstream())) {
            return false;
        }
        if (gateway != null && !gateway.equals(item.entry().gateway())) {
            return false;
        }
        Instant instant = item.operatorInstant();
        if (instant.isBefore(fromInclusive)) {
            return false;
        }
        return toInclusive == null || !instant.isAfter(toInclusive);
    }

    private static void validateEndpointAndBounds(String endpoint, Instant fromInclusive, Instant toInclusive) {
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        Objects.requireNonNull(fromInclusive, "fromInclusive must not be null");
        if (endpoint.isBlank()) {
            throw new IllegalArgumentException("endpoint must not be blank");
        }
        if (toInclusive != null && toInclusive.isBefore(fromInclusive)) {
            throw new IllegalArgumentException("toInclusive must not be before fromInclusive");
        }
    }
}
