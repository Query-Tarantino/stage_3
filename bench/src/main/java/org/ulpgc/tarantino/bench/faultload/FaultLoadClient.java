package org.ulpgc.tarantino.bench.faultload;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Single-request HTTP client boundary for {@link OpenLoopLoadGenerator} (SPEC §8.4).
 *
 * <p>Implementations must execute at most one HTTP attempt per call with no automatic client-side retries.</p>
 */
public interface FaultLoadClient extends AutoCloseable {

    /** Result of executing one single-attempt HTTP request. */
    sealed interface Response permits HttpReply, TimedOut, ConnectionFailed {
    }

    /** HTTP response returned by the gateway along with SPEC §6.3 response headers. */
    record HttpReply(
            int status,
            Optional<String> requestId,
            Optional<String> worker,
            Optional<String> node,
            Optional<String> indexVersion) implements Response {

        public HttpReply {
            if (status < 100 || status > 599) {
                throw new IllegalArgumentException("HTTP status must be in 100..599: " + status);
            }
            Objects.requireNonNull(requestId, "requestId must not be null");
            Objects.requireNonNull(worker, "worker must not be null");
            Objects.requireNonNull(node, "node must not be null");
            Objects.requireNonNull(indexVersion, "indexVersion must not be null");
        }
    }

    /** Client request timeout expired before receiving a response. */
    record TimedOut(String reason) implements Response {
    }

    /** Transport or connection error prevented receiving an HTTP response. */
    record ConnectionFailed(String reason) implements Response {
    }

    /** Executes one GET request to {@code path} bounded by {@code timeout} with zero retries. */
    Response execute(String path, Duration timeout) throws InterruptedException;

    @Override
    default void close() {
    }
}
