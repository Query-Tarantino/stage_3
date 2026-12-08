package org.ulpgc.tarantino.bench.faultload;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.stream.Collectors;

/**
 * Immutable observation of one scheduled tick of the open-loop load generator (SPEC §6.3, §8.4 and §9).
 *
 * <p>Preserves {@code scheduledAt}, {@code startedAt} and {@code completedAt} separately so scheduling lag and
 * open-loop pacing remain observable. Requests dropped due to concurrency saturation are recorded with
 * {@link Outcome#SATURATED} and empty HTTP status, distinct from {@link Outcome#HTTP_ERROR}.</p>
 */
public record FaultLoadSample(
        long sequenceNumber,
        String path,
        Instant scheduledAt,
        Optional<Instant> startedAt,
        Instant completedAt,
        OptionalInt status,
        OptionalLong latencyMicros,
        Optional<String> requestId,
        Optional<String> worker,
        Optional<String> node,
        Optional<String> indexVersion,
        Outcome outcome) {

    private static final String DOCUMENTS_PREFIX = "/documents/";
    private static final int HTTP_OK = 200;

    /** Explicit outcome classification for every scheduled open-loop request. */
    public enum Outcome {
        COMPLETED,
        HTTP_ERROR,
        TIMEOUT,
        CONNECTION_ERROR,
        SATURATED,
        CANCELLED
    }

    public FaultLoadSample {
        if (sequenceNumber < 1L) {
            throw new IllegalArgumentException("sequenceNumber must be >= 1: " + sequenceNumber);
        }
        Objects.requireNonNull(path, "path must not be null");
        if (path.isBlank()) {
            throw new IllegalArgumentException("path must not be blank");
        }
        Objects.requireNonNull(scheduledAt, "scheduledAt must not be null");
        Objects.requireNonNull(startedAt, "startedAt must not be null");
        Objects.requireNonNull(completedAt, "completedAt must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(latencyMicros, "latencyMicros must not be null");
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(worker, "worker must not be null");
        Objects.requireNonNull(node, "node must not be null");
        Objects.requireNonNull(indexVersion, "indexVersion must not be null");
        Objects.requireNonNull(outcome, "outcome must not be null");

        if (status.isPresent()) {
            int code = status.getAsInt();
            if (code < 100 || code > 599) {
                throw new IllegalArgumentException("HTTP status must be in 100..599: " + code);
            }
        }
        if (latencyMicros.isPresent() && latencyMicros.getAsLong() < 0L) {
            throw new IllegalArgumentException("latencyMicros must be non-negative: " + latencyMicros.getAsLong());
        }
        requestId = normalizeOptional(requestId);
        worker = normalizeOptional(worker);
        node = normalizeOptional(node);
        indexVersion = normalizeOptional(indexVersion);

        if (outcome == Outcome.COMPLETED && (status.isEmpty() || status.getAsInt() != HTTP_OK)) {
            throw new IllegalArgumentException("Outcome.COMPLETED requires HTTP status 200");
        }
        if (outcome == Outcome.HTTP_ERROR && (status.isEmpty() || status.getAsInt() == HTTP_OK)) {
            throw new IllegalArgumentException("Outcome.HTTP_ERROR requires a non-200 HTTP status");
        }
        if (outcome == Outcome.SATURATED && (status.isPresent() || startedAt.isPresent())) {
            throw new IllegalArgumentException("Outcome.SATURATED must have empty status and empty startedAt");
        }
    }

    /** Formats a query string as {@code /documents/<words>} with UTF-8 encoded words joined by {@code +} (SPEC §6.1). */
    public static String documentsPath(String query) {
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Query must not be blank");
        }
        String joined = Arrays.stream(trimmed.split("\\s+"))
                .map(word -> URLEncoder.encode(word, StandardCharsets.UTF_8).replace("+", "%20"))
                .collect(Collectors.joining("+"));
        return DOCUMENTS_PREFIX + joined;
    }

    /** Difference between actual execution start and scheduled instant, when execution started. */
    public Optional<Duration> schedulingLag() {
        return startedAt.map(start -> Duration.between(scheduledAt, start));
    }

    private static Optional<String> normalizeOptional(Optional<String> value) {
        return value.map(String::strip).filter(text -> !text.isEmpty());
    }
}
