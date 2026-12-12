package org.ulpgc.tarantino.query.model;

/**
 * Thrown when an active index state cannot serve a request because its backing index data is missing or unavailable
 * (SPEC §11.3), mapped to HTTP {@code 503 DEPENDENCY_UNAVAILABLE} at the HTTP boundary.
 */
public class IndexUnavailableException extends RuntimeException {

    public IndexUnavailableException(String message) {
        super(message);
    }
}
