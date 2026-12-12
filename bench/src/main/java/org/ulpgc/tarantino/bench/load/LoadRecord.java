package org.ulpgc.tarantino.bench.load;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * One measured request of {@code bench load} and its RFC 4180 CSV row in {@code load/<trial>-<phase>.csv.gz}
 * (SPEC §4.8, §6.1, §6.3 and §9).
 */
public record LoadRecord(
        Instant instant,
        String path,
        Integer status,
        long latencyMicros,
        String requestId,
        String worker,
        String node,
        String indexVersion,
        String computedBy,
        ErrorKind errorKind) {

    public static final String CSV_HEADER =
            "instant,path,status,latency_us,request_id,worker,node,index_version,computed_by,error_kind";
    public static final String HEADER_REQUEST_ID = "X-Request-Id";
    public static final String HEADER_TRACE = "X-Tarantino-Trace";
    public static final String HEADER_WORKER = "X-Tarantino-Worker";
    public static final String HEADER_NODE = "X-Tarantino-Node";
    public static final String HEADER_INDEX_VERSION = "X-Tarantino-Index-Version";
    public static final String HEADER_COMPUTED_BY = "X-Tarantino-Computed-By";
    public static final String TRACE_VALUE = "1";

    private static final String DOCUMENTS_PREFIX = "/documents/";

    /** Classification of a single search request outcome (SPEC §9). */
    public enum ErrorKind {
        NONE,
        HTTP_ERROR,
        TIMEOUT,
        CONNECTION_ERROR;

        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Aggregate figures of one measured closed-loop load phase (SPEC §9). */
    public record LoadSummary(
            long totalRequests,
            long okRequests,
            long searchErrors,
            long searchTimeouts,
            long searchLatencyMaxMicros,
            Path outputFile) {
    }

    /** Formats a query as {@code /documents/<words>} with UTF-8 percent-encoded words joined by {@code +}. */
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

    /** Formats a single field for RFC 4180 CSV output, representing absent values as empty strings. */
    public static String csvField(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (value.indexOf(',') >= 0 || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    /** Serializes this record as one CSV line matching {@link #CSV_HEADER}. */
    public String toCsvLine() {
        return String.join(",",
                csvField(instant == null ? "" : instant.toString()),
                csvField(path),
                status == null ? "" : Integer.toString(status),
                Long.toString(Math.max(0L, latencyMicros)),
                csvField(requestId),
                csvField(worker),
                csvField(node),
                csvField(indexVersion),
                csvField(computedBy),
                csvField(errorKind.value()));
    }
}
