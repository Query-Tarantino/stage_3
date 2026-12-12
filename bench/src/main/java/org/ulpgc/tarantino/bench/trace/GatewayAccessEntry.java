package org.ulpgc.tarantino.bench.trace;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One nginx JSON access log entry from {@code gateway/<node>.log.gz} (SPEC §4.8 and §12.3).
 *
 * <p>Preserves raw {@code upstream_addr}, {@code upstream_status} and {@code upstream_response_time} strings alongside
 * their parsed attempt lists so retries ({@code ", "}) and internal redirects ({@code " : "}) retain per-attempt detail
 * without fabricating missing entries when list lengths disagree. HTTP {@code 499} indicates client abort observed by
 * nginx and is kept distinct from client-side timeout classification.</p>
 */
public record GatewayAccessEntry(
        Instant time,
        String requestId,
        String method,
        String uri,
        int status,
        String rawUpstreamAddr,
        String rawUpstreamStatus,
        double requestTimeSeconds,
        String rawUpstreamResponseTime,
        List<String> upstreamAddrs,
        List<String> upstreamStatuses,
        List<String> upstreamResponseTimes) {

    public static final int CLIENT_ABORT_STATUS = 499;

    private static final String INTERNAL_REDIRECT_SEPARATOR = " : ";

    public GatewayAccessEntry {
        Objects.requireNonNull(time, "time must not be null");
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(method, "method must not be null");
        Objects.requireNonNull(uri, "uri must not be null");
        if (method.isBlank()) {
            throw new IllegalArgumentException("method must not be blank");
        }
        if (uri.isBlank()) {
            throw new IllegalArgumentException("uri must not be blank");
        }
        if (status < 100 || status > 599) {
            throw new IllegalArgumentException("status must be a valid HTTP status code: " + status);
        }
        if (!Double.isFinite(requestTimeSeconds) || requestTimeSeconds < 0.0) {
            throw new IllegalArgumentException("requestTimeSeconds must be finite and non-negative: " + requestTimeSeconds);
        }
        rawUpstreamAddr = Objects.requireNonNull(rawUpstreamAddr, "rawUpstreamAddr must not be null");
        rawUpstreamStatus = Objects.requireNonNull(rawUpstreamStatus, "rawUpstreamStatus must not be null");
        rawUpstreamResponseTime = Objects.requireNonNull(rawUpstreamResponseTime, "rawUpstreamResponseTime must not be null");
        upstreamAddrs = List.copyOf(Objects.requireNonNull(upstreamAddrs, "upstreamAddrs must not be null"));
        upstreamStatuses = List.copyOf(Objects.requireNonNull(upstreamStatuses, "upstreamStatuses must not be null"));
        upstreamResponseTimes = List.copyOf(Objects.requireNonNull(upstreamResponseTimes, "upstreamResponseTimes must not be null"));
    }

    /** Number of upstream endpoints nginx attempted to contact for this request. */
    public int upstreamAttemptCount() {
        return upstreamAddrs.size();
    }

    /** {@code true} when nginx attempted more than one upstream endpoint for this request. */
    public boolean retried() {
        return upstreamAddrs.size() > 1;
    }

    /** {@code true} when at least one upstream endpoint was contacted. */
    public boolean hasUpstream() {
        return !upstreamAddrs.isEmpty();
    }

    /** {@code true} when nginx answered without contacting any upstream endpoint. */
    public boolean hasNoUpstream() {
        return upstreamAddrs.isEmpty();
    }

    /** First upstream endpoint attempted, or empty when no upstream was contacted. */
    public Optional<String> firstUpstreamAddr() {
        return upstreamAddrs.isEmpty() ? Optional.empty() : Optional.of(upstreamAddrs.getFirst());
    }

    /** Final upstream endpoint attempted, or empty when no upstream was contacted. */
    public Optional<String> finalUpstreamAddr() {
        return upstreamAddrs.isEmpty() ? Optional.empty() : Optional.of(upstreamAddrs.getLast());
    }

    /** Final upstream status token reported by nginx, or empty when none was logged. */
    public Optional<String> finalUpstreamStatus() {
        return upstreamStatuses.isEmpty() ? Optional.empty() : Optional.of(upstreamStatuses.getLast());
    }

    /** Final HTTP response status returned by the gateway. */
    public int finalStatus() {
        return status;
    }

    /**
     * {@code true} when nginx logged HTTP {@code 499} (client closed connection before receiving a response).
     * This is distinct from a load-client timeout observation.
     */
    public boolean clientAborted() {
        return status == CLIENT_ABORT_STATUS;
    }

    /** {@code true} when nginx logged an internal redirect group separator ({@code " : "}) in upstream fields. */
    public boolean hadInternalRedirect() {
        return rawUpstreamAddr.contains(INTERNAL_REDIRECT_SEPARATOR)
                || rawUpstreamStatus.contains(INTERNAL_REDIRECT_SEPARATOR)
                || rawUpstreamResponseTime.contains(INTERNAL_REDIRECT_SEPARATOR);
    }

    /**
     * {@code true} when {@code upstream_addr}, {@code upstream_status} and {@code upstream_response_time} contain the
     * same number of parsed entries.
     */
    public boolean hasConsistentUpstreamLists() {
        return upstreamAddrs.size() == upstreamStatuses.size()
                && upstreamAddrs.size() == upstreamResponseTimes.size();
    }
}
