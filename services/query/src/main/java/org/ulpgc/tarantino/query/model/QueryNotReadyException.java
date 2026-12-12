package org.ulpgc.tarantino.query.model;

/** Thrown when {@code query} is not active, loading or degraded and must answer {@code 503 NOT_READY} (SPEC §4.5 and §12.2). */
public class QueryNotReadyException extends RuntimeException {

    public QueryNotReadyException(String message) {
        super(message);
    }
}
