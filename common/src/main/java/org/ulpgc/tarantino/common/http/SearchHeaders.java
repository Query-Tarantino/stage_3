package org.ulpgc.tarantino.common.http;

/** The headers of every answer of the four public routes, and the trace request (SPEC §6.3). */
public final class SearchHeaders {

    public static final String REQUEST_ID = "X-Request-Id";
    public static final String WORKER = "X-Tarantino-Worker";
    public static final String NODE = "X-Tarantino-Node";
    public static final String INDEX_VERSION = "X-Tarantino-Index-Version";
    public static final String TRACE = "X-Tarantino-Trace";
    public static final String COMPUTED_BY = "X-Tarantino-Computed-By";
    /** The value of {@link #TRACE} that asks for {@link #COMPUTED_BY} and the {@code task} lines. */
    public static final String TRACED = "1";

    private SearchHeaders() {
    }
}
