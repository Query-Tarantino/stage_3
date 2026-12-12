package org.ulpgc.tarantino.query.model;

import java.time.Duration;

/** Request-scoped tracing context forwarded to the postings reader (SPEC §4.8 and §6.3). */
public record SearchContext(String requestId, boolean trace, long startedAtNanos) {

    public SearchContext(String requestId, boolean trace) {
        this(requestId, trace, System.nanoTime());
    }

    public long deadline(Duration timeout) {
        return startedAtNanos + timeout.toNanos();
    }

    public static SearchContext untraced(String requestId) {
        return new SearchContext(requestId, false);
    }
}
