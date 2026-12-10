package org.ulpgc.tarantino.bench.health;

import java.io.IOException;
import java.util.List;

/** Client for querying Consul's {@code /v1/health/service/<service>} endpoint (SPEC §12.1 and §12.4). */
public interface ConsulHealthClient extends AutoCloseable {

    String DEFAULT_SERVICE = "tarantino-query";

    /** Queries all registered instances of {@code serviceName} regardless of passing state, in deterministic order. */
    List<ServiceHealth> fetch(String serviceName) throws ConsulQueryException, InterruptedException;

    /** Queries {@link #DEFAULT_SERVICE}. */
    default List<ServiceHealth> fetch() throws ConsulQueryException, InterruptedException {
        return fetch(DEFAULT_SERVICE);
    }

    @Override
    default void close() {
    }

    /** Controlled failure raised when Consul cannot be reached, returns non-200 HTTP, times out or yields invalid JSON. */
    final class ConsulQueryException extends IOException {

        public enum Kind {
            HTTP_ERROR,
            TIMEOUT,
            CONNECTION_ERROR,
            INVALID_RESPONSE
        }

        private final Kind kind;
        private final Integer httpStatus;

        public ConsulQueryException(Kind kind, Integer httpStatus, String message) {
            super(message);
            this.kind = kind;
            this.httpStatus = httpStatus;
        }

        public ConsulQueryException(Kind kind, Integer httpStatus, String message, Throwable cause) {
            super(message, cause);
            this.kind = kind;
            this.httpStatus = httpStatus;
        }

        public Kind kind() {
            return kind;
        }

        public Integer httpStatus() {
            return httpStatus;
        }
    }
}
