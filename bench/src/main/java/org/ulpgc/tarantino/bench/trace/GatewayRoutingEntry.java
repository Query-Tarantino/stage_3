package org.ulpgc.tarantino.bench.trace;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * One {@code routing} line emitted by {@code consul-template} after reloading nginx upstreams (SPEC §4.8 and §12.3).
 *
 * <p>Format: {@code routing upstream=query_ready members=<sorted-endpoints-or-dash> at=<Instant> gateway=<node>}.
 * {@code members=-} is represented as an empty immutable list.</p>
 */
public record GatewayRoutingEntry(
        String upstream,
        List<String> members,
        Instant at,
        String gateway) {

    public GatewayRoutingEntry {
        Objects.requireNonNull(upstream, "upstream must not be null");
        Objects.requireNonNull(members, "members must not be null");
        Objects.requireNonNull(at, "at must not be null");
        Objects.requireNonNull(gateway, "gateway must not be null");
        if (upstream.isBlank()) {
            throw new IllegalArgumentException("upstream must not be blank");
        }
        if (gateway.isBlank()) {
            throw new IllegalArgumentException("gateway must not be blank");
        }
        for (String member : members) {
            if (member == null || member.isBlank()) {
                throw new IllegalArgumentException("routing member must not be null or blank");
            }
        }
        members = List.copyOf(members);
    }

    /** {@code true} when no passing member is present in the rendered upstream. */
    public boolean isEmpty() {
        return members.isEmpty();
    }

    /** {@code true} when {@code endpoint} (typically {@code host:port}) is present in {@link #members()}. */
    public boolean containsMember(String endpoint) {
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        return members.contains(endpoint);
    }
}
