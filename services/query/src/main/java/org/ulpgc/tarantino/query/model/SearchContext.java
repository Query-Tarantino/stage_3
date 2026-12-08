package org.ulpgc.tarantino.query.model;

/** Request-scoped tracing context forwarded to the postings reader (SPEC §4.8 and §6.3). */
public record SearchContext(String requestId, boolean trace) {

    public static SearchContext untraced(String requestId) {
        return new SearchContext(requestId, false);
    }
}
