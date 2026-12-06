package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import static java.net.HttpURLConnection.HTTP_OK;
import static java.net.HttpURLConnection.HTTP_UNAVAILABLE;
import static org.ulpgc.tarantino.checks.ApiNames.BOOKS;
import static org.ulpgc.tarantino.checks.ApiNames.COMPUTED_BY_HEADER;
import static org.ulpgc.tarantino.checks.ApiNames.CONTENT_TYPE;
import static org.ulpgc.tarantino.checks.ApiNames.DESIGN;
import static org.ulpgc.tarantino.checks.ApiNames.DOWN;
import static org.ulpgc.tarantino.checks.ApiNames.GENERATION;
import static org.ulpgc.tarantino.checks.ApiNames.INDEX_VERSION;
import static org.ulpgc.tarantino.checks.ApiNames.INDEX_VERSION_HEADER;
import static org.ulpgc.tarantino.checks.ApiNames.LAG_SECONDS;
import static org.ulpgc.tarantino.checks.ApiNames.NODE;
import static org.ulpgc.tarantino.checks.ApiNames.NODE_HEADER;
import static org.ulpgc.tarantino.checks.ApiNames.READY;
import static org.ulpgc.tarantino.checks.ApiNames.REASONS;
import static org.ulpgc.tarantino.checks.ApiNames.REQUEST_ID;
import static org.ulpgc.tarantino.checks.ApiNames.RETRY_AFTER;
import static org.ulpgc.tarantino.checks.ApiNames.RETRY_AFTER_VALUE;
import static org.ulpgc.tarantino.checks.ApiNames.STATUS;
import static org.ulpgc.tarantino.checks.ApiNames.WORKER_HEADER;
import static org.ulpgc.tarantino.checks.ApiNames.WORKER_ID;
import static org.ulpgc.tarantino.checks.CheckAssertions.assertEquals;
import static org.ulpgc.tarantino.checks.CheckAssertions.assertTrue;

/**
 * Validates Stage 3 HTTP headers, liveness ({@code /health}) and search readiness ({@code /ready/query}) payloads
 * according to SPEC 2.1 §6.3, §6.5, §6.6, §6.8 and §12.2.
 */
final class Stage3HeaderChecks {

    private static final Pattern INDEX_VERSION_PATTERN = Pattern.compile("^g[1-9][0-9]*-b[0-9]+-[0-9a-f]{8}$");
    private static final Pattern COMPUTED_BY_PATTERN = Pattern.compile("^[^,\\s]+(,[^,\\s]+)*$");
    private static final Set<String> VALID_DESIGNS = Set.of("local", "grid");
    private static final Set<String> VALID_HEALTH_DOWN = Set.of("mongo", "hazelcast");
    private static final Set<String> VALID_READINESS_REASONS = Set.of(
            "role_not_active", "loading", "lagging", "grid_not_joined", "grid_degraded");
    private static final String JSON_MEDIA_TYPE = "application/json";

    private Stage3HeaderChecks() {
    }

    static void assertPublicOkHeaders(CheckedClient.Response response, boolean traced, String context) {
        assertNonBlankHeader(response, REQUEST_ID, context);
        assertNonBlankHeader(response, WORKER_HEADER, context);
        assertNonBlankHeader(response, NODE_HEADER, context);
        String indexVersion = response.header(INDEX_VERSION_HEADER);
        assertTrue(indexVersion != null && INDEX_VERSION_PATTERN.matcher(indexVersion).matches(),
                context + " has valid " + INDEX_VERSION_HEADER + " (was: " + indexVersion + ")");
        String computedBy = response.header(COMPUTED_BY_HEADER);
        if (traced) {
            assertTrue(computedBy != null && COMPUTED_BY_PATTERN.matcher(computedBy).matches(),
                    context + " traced 200 has valid " + COMPUTED_BY_HEADER + " (was: " + computedBy + ")");
        } else {
            assertTrue(computedBy == null,
                    context + " untraced 200 omits " + COMPUTED_BY_HEADER + " (was: " + computedBy + ")");
        }
    }

    static void assertPublicErrorHeaders(CheckedClient.Response response, boolean expectIndexVersion, String context) {
        assertNonBlankHeader(response, REQUEST_ID, context);
        assertTrue(response.header(COMPUTED_BY_HEADER) == null,
                context + " error response omits " + COMPUTED_BY_HEADER);
        String indexVersion = response.header(INDEX_VERSION_HEADER);
        if (expectIndexVersion) {
            assertTrue(indexVersion != null && INDEX_VERSION_PATTERN.matcher(indexVersion).matches(),
                    context + " has valid " + INDEX_VERSION_HEADER + " (was: " + indexVersion + ")");
        } else if (response.status() == HTTP_UNAVAILABLE || response.status() == 400) {
            assertTrue(indexVersion == null,
                    context + " status " + response.status() + " omits " + INDEX_VERSION_HEADER);
        }
        if (response.status() == HTTP_UNAVAILABLE) {
            assertEquals(RETRY_AFTER_VALUE, response.header(RETRY_AFTER),
                    context + " 503 carries " + RETRY_AFTER + ": " + RETRY_AFTER_VALUE);
        }
    }

    static void assertHealthResponse(CheckedClient.Response response, String target) {
        assertTrue(response.status() == HTTP_OK || response.status() == HTTP_UNAVAILABLE,
                "/health of " + target + " answers 200 or 503 (was " + response.status() + ")");
        assertJsonContentType(response, "/health of " + target);
        JsonNode body = response.json();
        assertTrue(body != null && body.isObject() && body.hasNonNull(STATUS),
                "/health of " + target + " has a status field");
        String status = body.get(STATUS).asText();
        if (response.status() == HTTP_OK) {
            assertEquals("UP", status, "/health 200 status of " + target);
            assertTrue(!body.has(DOWN), "/health 200 of " + target + " has no down list");
            return;
        }
        assertEquals("DOWN", status, "/health 503 status of " + target);
        assertEquals(RETRY_AFTER_VALUE, response.header(RETRY_AFTER),
                "/health 503 of " + target + " carries Retry-After: 5");
        assertTrue(body.has(DOWN) && body.get(DOWN).isArray() && !body.get(DOWN).isEmpty(),
                "/health 503 of " + target + " has non-empty down array");
        for (JsonNode entry : body.get(DOWN)) {
            String dep = entry.asText();
            assertTrue(VALID_HEALTH_DOWN.contains(dep),
                    "/health 503 of " + target + " lists valid Stage 3 dependency (was: " + dep + ")");
        }
    }

    static void assertReadinessResponse(CheckedClient.Response response, String target) {
        assertTrue(response.status() == HTTP_OK || response.status() == HTTP_UNAVAILABLE,
                "/ready/query of " + target + " answers 200 or 503 (was " + response.status() + ")");
        assertJsonContentType(response, "/ready/query of " + target);
        JsonNode body = response.json();
        assertTrue(body != null && body.isObject(), "/ready/query of " + target + " has JSON object body");
        assertTrue(body.has(READY) && body.get(READY).isBoolean(), "/ready/query of " + target + " has boolean ready");
        assertTrue(body.hasNonNull(WORKER_ID) && !body.get(WORKER_ID).asText().isBlank(),
                "/ready/query of " + target + " has worker_id");
        assertTrue(body.hasNonNull(NODE) && !body.get(NODE).asText().isBlank(),
                "/ready/query of " + target + " has node");
        assertTrue(body.hasNonNull(DESIGN) && VALID_DESIGNS.contains(body.get(DESIGN).asText()),
                "/ready/query of " + target + " has valid design");
        assertTrue(body.has(GENERATION), "/ready/query of " + target + " has generation");
        assertTrue(body.has(INDEX_VERSION), "/ready/query of " + target + " has index_version");
        assertTrue(body.has(BOOKS) && body.get(BOOKS).isInt() && body.get(BOOKS).asInt() >= 0,
                "/ready/query of " + target + " has non-negative books");
        assertTrue(body.has(LAG_SECONDS) && body.get(LAG_SECONDS).isIntegralNumber() && body.get(LAG_SECONDS).asLong() >= 0,
                "/ready/query of " + target + " has non-negative lag_seconds");
        assertTrue(body.has(REASONS) && body.get(REASONS).isArray(),
                "/ready/query of " + target + " has reasons array");

        boolean ready = body.get(READY).asBoolean();
        if (response.status() == HTTP_OK) {
            assertTrue(ready, "/ready/query 200 of " + target + " has ready=true");
            assertTrue(body.get(REASONS).isEmpty(), "/ready/query 200 of " + target + " has empty reasons");
            assertTrue(!body.get(GENERATION).isNull() && body.get(GENERATION).asInt() >= 1,
                    "/ready/query 200 of " + target + " has positive generation");
            assertTrue(!body.get(INDEX_VERSION).isNull()
                            && INDEX_VERSION_PATTERN.matcher(body.get(INDEX_VERSION).asText()).matches(),
                    "/ready/query 200 of " + target + " has valid index_version");
            return;
        }
        assertTrue(!ready, "/ready/query 503 of " + target + " has ready=false");
        assertTrue(!body.get(REASONS).isEmpty(), "/ready/query 503 of " + target + " lists at least one reason");
        for (JsonNode reasonNode : body.get(REASONS)) {
            String reason = reasonNode.asText();
            assertTrue(VALID_READINESS_REASONS.contains(reason),
                    "/ready/query 503 of " + target + " lists valid reason (was: " + reason + ")");
        }
        if (!body.get(INDEX_VERSION).isNull()) {
            assertTrue(INDEX_VERSION_PATTERN.matcher(body.get(INDEX_VERSION).asText()).matches(),
                    "/ready/query 503 of " + target + " has valid index_version when non-null");
        }
    }

    static boolean isValidIndexVersion(String value) {
        return value != null && INDEX_VERSION_PATTERN.matcher(value).matches();
    }

    private static void assertNonBlankHeader(CheckedClient.Response response, String headerName, String context) {
        String value = response.header(headerName);
        assertTrue(value != null && !value.isBlank(), context + " has non-blank " + headerName);
    }

    private static void assertJsonContentType(CheckedClient.Response response, String context) {
        String contentType = response.header(CONTENT_TYPE);
        assertTrue(contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith(JSON_MEDIA_TYPE),
                context + " Content-Type is " + JSON_MEDIA_TYPE + " (was: " + contentType + ")");
    }
}
