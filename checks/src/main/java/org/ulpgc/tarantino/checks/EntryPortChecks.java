package org.ulpgc.tarantino.checks;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

import static java.net.HttpURLConnection.HTTP_NOT_FOUND;
import static org.ulpgc.tarantino.checks.ApiNames.CODE;
import static org.ulpgc.tarantino.checks.ApiNames.CONTENT_TYPE;
import static org.ulpgc.tarantino.checks.ApiNames.DETAIL;
import static org.ulpgc.tarantino.checks.ApiNames.HEALTH;
import static org.ulpgc.tarantino.checks.ApiNames.INTERNAL_DOCUMENTS;
import static org.ulpgc.tarantino.checks.ApiNames.INTERNAL_PLACEMENT;
import static org.ulpgc.tarantino.checks.ApiNames.INTERNAL_TIME;
import static org.ulpgc.tarantino.checks.ApiNames.READY_QUERY;
import static org.ulpgc.tarantino.checks.ApiNames.REQUEST_ID;
import static org.ulpgc.tarantino.checks.ApiNames.STATUS;
import static org.ulpgc.tarantino.checks.ApiNames.TITLE;
import static org.ulpgc.tarantino.checks.CheckAssertions.assertEquals;
import static org.ulpgc.tarantino.checks.CheckAssertions.assertStatus;
import static org.ulpgc.tarantino.checks.CheckAssertions.assertTrue;
import static org.ulpgc.tarantino.checks.SampleBooks.PRIDE_AND_PREJUDICE;

/**
 * Verifies that unknown paths on both gateway ports and all non-public internal/health/readiness paths on the public
 * port return {@code 404} Problem Details without {@code code} (SPEC §6.1 and §6.6).
 */
final class EntryPortChecks {

    private static final Logger LOGGER = LoggerFactory.getLogger(EntryPortChecks.class);
    private static final String UNKNOWN_PATH = "/unknown-path";
    private static final String BOOK_WITHOUT_ID = "/books/";
    private static final String UNKNOWN_INGEST_PATH = "/ingest/unknown-path";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final List<String> NON_PUBLIC_PATHS = List.of(
            HEALTH,
            READY_QUERY,
            INTERNAL_PLACEMENT,
            INTERNAL_TIME,
            INTERNAL_DOCUMENTS + PRIDE_AND_PREJUDICE
    );

    private final CheckedClient client;
    private final String publicUrl;
    private final String operationalUrl;

    EntryPortChecks(CheckedClient client, String publicUrl, String operationalUrl) {
        this.client = client;
        this.publicUrl = publicUrl;
        this.operationalUrl = operationalUrl;
    }

    void check() throws IOException, InterruptedException {
        LOGGER.info("Checking 404 Problem Details for unknown and non-public paths");
        checkUnknownPath(publicUrl + UNKNOWN_PATH, true);
        checkUnknownPath(operationalUrl + UNKNOWN_PATH, false);
        checkUnknownPath(publicUrl + BOOK_WITHOUT_ID, true);
        checkUnknownPath(operationalUrl + UNKNOWN_INGEST_PATH, false);
        for (String internalPath : NON_PUBLIC_PATHS) {
            checkUnknownPath(publicUrl + internalPath, true);
        }
    }

    private void checkUnknownPath(String url, boolean requireRequestId) throws IOException, InterruptedException {
        CheckedClient.Response response = client.getRaw(url);
        String notFound = "the 404 of " + url;
        assertStatus(HTTP_NOT_FOUND, response, "GET " + url);
        if (requireRequestId) {
            String requestId = response.header(REQUEST_ID);
            assertTrue(requestId != null && !requestId.isBlank(), notFound + " carries " + REQUEST_ID);
        }
        String contentType = response.header(CONTENT_TYPE);
        assertTrue(contentType != null, notFound + " has a Content-Type");
        assertTrue(contentType.toLowerCase(Locale.ROOT).startsWith(PROBLEM_JSON), notFound + " is " + PROBLEM_JSON);
        assertTrue(response.json() != null, notFound + " has a JSON body");
        client.validator().validateProblem(response.json());
        assertEquals(HTTP_NOT_FOUND, response.json().get(STATUS).asInt(), "the status field of " + notFound);
        assertTrue(response.json().has(TITLE), notFound + " has a title");
        assertTrue(response.json().has(DETAIL), notFound + " has a detail");
        assertTrue(!response.json().has(CODE), notFound + " has no code");
    }
}
