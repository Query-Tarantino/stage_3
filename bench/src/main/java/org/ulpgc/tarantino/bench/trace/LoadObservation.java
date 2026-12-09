package org.ulpgc.tarantino.bench.trace;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * Internal observation of one search request recorded by a load generator on the operator machine's clock
 * (SPEC §8.4 and §9).
 *
 * <p>Absent HTTP statuses, latencies, request identifiers, workers and nodes are represented explicitly rather than
 * using sentinel zeros or empty strings. The probe columns of {@code fault-load.csv} are not read: the trace needs
 * only the status, the latency and who answered.</p>
 */
public record LoadObservation(
        Instant instant,
        String path,
        OptionalInt status,
        OptionalLong latencyMicros,
        Optional<String> requestId,
        Optional<String> worker,
        Optional<String> node,
        ErrorKind errorKind) {

    private static final double MICROS_PER_MILLI = 1_000.0;
    private static final int HTTP_OK = 200;

    /** Outcome category of a client-side search request (SPEC §8.4 and §9). */
    public enum ErrorKind {
        NONE,
        HTTP_ERROR,
        TIMEOUT,
        CONNECTION_ERROR,
        SATURATED,
        CANCELLED
    }

    public LoadObservation {
        Objects.requireNonNull(instant, "instant must not be null");
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(latencyMicros, "latencyMicros must not be null");
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(worker, "worker must not be null");
        Objects.requireNonNull(node, "node must not be null");
        Objects.requireNonNull(errorKind, "errorKind must not be null");
        if (path.isBlank()) {
            throw new IllegalArgumentException("path must not be blank");
        }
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

        if (errorKind == ErrorKind.NONE && (status.isEmpty() || status.getAsInt() != HTTP_OK)) {
            throw new IllegalArgumentException("ErrorKind.NONE requires HTTP status 200");
        }
        if (errorKind == ErrorKind.HTTP_ERROR && (status.isEmpty() || status.getAsInt() == HTTP_OK)) {
            throw new IllegalArgumentException("ErrorKind.HTTP_ERROR requires a non-200 HTTP status");
        }
        if ((errorKind == ErrorKind.SATURATED || errorKind == ErrorKind.CANCELLED) && status.isPresent()) {
            throw new IllegalArgumentException("ErrorKind." + errorKind + " must have empty HTTP status");
        }
    }

    /** Creates a successful HTTP 200 observation. */
    public static LoadObservation ok(
            Instant instant,
            String path,
            long latencyMicros,
            String requestId,
            String worker,
            String node) {
        return new LoadObservation(
                instant,
                path,
                OptionalInt.of(HTTP_OK),
                OptionalLong.of(latencyMicros),
                Optional.ofNullable(requestId),
                Optional.ofNullable(worker),
                Optional.ofNullable(node),
                ErrorKind.NONE);
    }

    /** Creates an HTTP error observation (non-200 HTTP status received from the gateway). */
    public static LoadObservation httpError(
            Instant instant,
            String path,
            int status,
            long latencyMicros,
            String requestId,
            String worker,
            String node) {
        return new LoadObservation(
                instant,
                path,
                OptionalInt.of(status),
                OptionalLong.of(latencyMicros),
                Optional.ofNullable(requestId),
                Optional.ofNullable(worker),
                Optional.ofNullable(node),
                ErrorKind.HTTP_ERROR);
    }

    /** Creates a client-side timeout observation with no HTTP status. */
    public static LoadObservation timeout(Instant instant, String path, OptionalLong latencyMicros) {
        return new LoadObservation(
                instant,
                path,
                OptionalInt.empty(),
                latencyMicros,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                ErrorKind.TIMEOUT);
    }

    /** Creates a client-side connection error observation with no HTTP status. */
    public static LoadObservation connectionError(Instant instant, String path, OptionalLong latencyMicros) {
        return new LoadObservation(
                instant,
                path,
                OptionalInt.empty(),
                latencyMicros,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                ErrorKind.CONNECTION_ERROR);
    }

    /** Creates a saturated open-loop drop observation (never sent; neither success nor failure per SPEC §8.4). */
    public static LoadObservation saturated(Instant instant, String path) {
        return new LoadObservation(
                instant,
                path,
                OptionalInt.empty(),
                OptionalLong.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                ErrorKind.SATURATED);
    }

    /** Creates a cancelled open-loop observation cut by shutdown (neither success nor failure per SPEC §8.4). */
    public static LoadObservation cancelled(Instant instant, String path, OptionalLong latencyMicros) {
        return new LoadObservation(
                instant,
                path,
                OptionalInt.empty(),
                latencyMicros,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                ErrorKind.CANCELLED);
    }

    /** {@code true} when the request completed with HTTP 200 and {@link ErrorKind#NONE}. */
    public boolean isSuccess() {
        return errorKind == ErrorKind.NONE;
    }

    /** {@code true} when the request failed with an HTTP error, timeout or connection error. */
    public boolean isFailed() {
        return errorKind == ErrorKind.HTTP_ERROR
                || errorKind == ErrorKind.TIMEOUT
                || errorKind == ErrorKind.CONNECTION_ERROR;
    }

    /** {@code true} when the request received a non-200 HTTP response. */
    public boolean isHttpError() {
        return errorKind == ErrorKind.HTTP_ERROR;
    }

    /** {@code true} when the request expired on the client timeout. */
    public boolean isTimeout() {
        return errorKind == ErrorKind.TIMEOUT;
    }

    /** {@code true} when the client could not complete the connection. */
    public boolean isConnectionError() {
        return errorKind == ErrorKind.CONNECTION_ERROR;
    }

    /** Latency in milliseconds when {@link #latencyMicros()} is present. */
    public Optional<Double> latencyMillis() {
        return latencyMicros.isPresent()
                ? Optional.of(latencyMicros.getAsLong() / MICROS_PER_MILLI)
                : Optional.empty();
    }

    private static Optional<String> normalizeOptional(Optional<String> value) {
        return value.map(String::strip).filter(text -> !text.isEmpty());
    }
}
