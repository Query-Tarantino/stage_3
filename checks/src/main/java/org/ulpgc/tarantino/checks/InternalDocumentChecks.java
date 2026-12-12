package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

import static java.net.HttpURLConnection.HTTP_BAD_REQUEST;
import static java.net.HttpURLConnection.HTTP_NOT_FOUND;
import static java.net.HttpURLConnection.HTTP_OK;
import static java.net.HttpURLConnection.HTTP_UNAVAILABLE;
import static org.ulpgc.tarantino.checks.ApiNames.BODY;
import static org.ulpgc.tarantino.checks.ApiNames.BOOK_ID;
import static org.ulpgc.tarantino.checks.ApiNames.BYTES;
import static org.ulpgc.tarantino.checks.ApiNames.CODE;
import static org.ulpgc.tarantino.checks.ApiNames.HEADER;
import static org.ulpgc.tarantino.checks.ApiNames.INTERNAL_DOCUMENTS;
import static org.ulpgc.tarantino.checks.ApiNames.NODE;
import static org.ulpgc.tarantino.checks.ApiNames.PARAMETER;
import static org.ulpgc.tarantino.checks.ApiNames.RETRY_AFTER;
import static org.ulpgc.tarantino.checks.ApiNames.RETRY_AFTER_VALUE;
import static org.ulpgc.tarantino.checks.ApiNames.SHA256;
import static org.ulpgc.tarantino.checks.ApiNames.TARGET;
import static org.ulpgc.tarantino.checks.CheckAssertions.assertEquals;
import static org.ulpgc.tarantino.checks.CheckAssertions.assertStatus;
import static org.ulpgc.tarantino.checks.CheckAssertions.assertTrue;

/**
 * Validates the Stage 3 internal document endpoints on a worker ({@code /internal/documents/{book_id}},
 * {@code /digest} and {@code /replicate}, SPEC 2.1 §4.6 and §6.8), including SHA-256 digest consistency,
 * nonexistent book {@code 404 BOOK_NOT_FOUND}, invalid parameter {@code 400} and {@code 503 DEPENDENCY_UNAVAILABLE}.
 */
final class InternalDocumentChecks {

    private static final ObjectMapper MAPPER = TarantinoJson.mapper();
    private static final String BOOK_NOT_FOUND = "BOOK_NOT_FOUND";
    private static final String INVALID_PARAMETER = "INVALID_PARAMETER";
    private static final String DEPENDENCY_UNAVAILABLE = "DEPENDENCY_UNAVAILABLE";
    private static final String ZERO_SHA256 = "0".repeat(64);
    private static final String DIGEST_SUFFIX = "/digest";
    private static final String REPLICATE_SUFFIX = "/replicate";

    private final CheckedClient client;

    InternalDocumentChecks(CheckedClient client) {
        this.client = client;
    }

    void verifyWorkerDocuments(String workerBaseUrl, int existingBookId, int missingBookId, Optional<String> replicateTarget)
            throws IOException, InterruptedException {
        String base = stripTrailingSlash(workerBaseUrl);

        CheckedClient.Response docResponse = client.getRaw(base + INTERNAL_DOCUMENTS + existingBookId);
        assertStatus(HTTP_OK, docResponse, "GET /internal/documents/" + existingBookId);
        JsonNode doc = requireObject(docResponse, "GET /internal/documents/" + existingBookId);
        assertEquals(existingBookId, doc.path(BOOK_ID).asInt(-1), "book_id of stored document");
        assertTrue(doc.has(HEADER) && doc.get(HEADER).isTextual(), "stored document has string header");
        assertTrue(doc.has(BODY) && doc.get(BODY).isTextual(), "stored document has string body");
        assertTrue(doc.hasNonNull(SHA256), "stored document has sha256");

        String header = doc.get(HEADER).asText();
        String body = doc.get(BODY).asText();
        String expectedSha = computeSha256(header, body);
        long expectedBytes = utf8ByteLength(header, body);
        assertEquals(expectedSha, doc.get(SHA256).asText(), "computed SHA-256 matches GET /internal/documents/" + existingBookId);

        CheckedClient.Response digestResponse = client.getRaw(base + INTERNAL_DOCUMENTS + existingBookId + DIGEST_SUFFIX);
        assertStatus(HTTP_OK, digestResponse, "GET /internal/documents/" + existingBookId + DIGEST_SUFFIX);
        JsonNode digest = requireObject(digestResponse, "GET /internal/documents/" + existingBookId + DIGEST_SUFFIX);
        assertEquals(existingBookId, digest.path(BOOK_ID).asInt(-1), "book_id of document digest");
        assertTrue(digest.hasNonNull(NODE) && !digest.get(NODE).asText().isBlank(), "document digest has node");
        assertEquals(expectedSha, digest.path(SHA256).asText(), "digest sha256 matches stored document");
        assertEquals(expectedBytes, digest.path(BYTES).asLong(-1), "digest byte count matches stored document");

        CheckedClient.Response missingDoc = client.getRaw(base + INTERNAL_DOCUMENTS + missingBookId);
        assertProblem(missingDoc, HTTP_NOT_FOUND, BOOK_NOT_FOUND, null, "GET /internal/documents/" + missingBookId);

        CheckedClient.Response missingDigest = client.getRaw(base + INTERNAL_DOCUMENTS + missingBookId + DIGEST_SUFFIX);
        assertProblem(missingDigest, HTTP_NOT_FOUND, BOOK_NOT_FOUND, null, "GET /internal/documents/" + missingBookId + DIGEST_SUFFIX);

        CheckedClient.Response invalidId = client.getRaw(base + INTERNAL_DOCUMENTS + "0");
        assertProblem(invalidId, HTTP_BAD_REQUEST, INVALID_PARAMETER, BOOK_ID, "GET /internal/documents/0");

        String wrongDigestBody = MAPPER.writeValueAsString(Map.of(
                HEADER, "Title: Check\n",
                BODY, "Body text",
                SHA256, ZERO_SHA256
        ));
        CheckedClient.Response badPut = client.putRaw(base + INTERNAL_DOCUMENTS + missingBookId, wrongDigestBody);
        assertProblem(badPut, HTTP_BAD_REQUEST, INVALID_PARAMETER, SHA256, "PUT /internal/documents/" + missingBookId + " with bad sha256");

        if (replicateTarget.isPresent()) {
            String target = replicateTarget.get();
            String replicateBody = MAPPER.writeValueAsString(Map.of(TARGET, target));
            CheckedClient.Response replicateResponse = client.postRaw(
                    base + INTERNAL_DOCUMENTS + existingBookId + REPLICATE_SUFFIX, replicateBody);
            if (replicateResponse.status() == HTTP_OK) {
                JsonNode replicated = requireObject(replicateResponse, "POST replicate");
                assertEquals(existingBookId, replicated.path(BOOK_ID).asInt(-1), "replicated book_id");
                assertEquals(target, replicated.path(NODE).asText(), "replicated target node");
                assertEquals(expectedSha, replicated.path(SHA256).asText(), "replicated sha256 matches source");
                assertEquals(expectedBytes, replicated.path(BYTES).asLong(-1), "replicated bytes matches source");
            } else if (replicateResponse.status() == HTTP_BAD_REQUEST) {
                assertProblem(replicateResponse, HTTP_BAD_REQUEST, INVALID_PARAMETER, TARGET, "POST replicate 400");
                throw new AssertionError("Replication rejected with 400 INVALID_PARAMETER (target=" + target + " has no alive worker)");
            } else if (replicateResponse.status() == HTTP_NOT_FOUND) {
                assertProblem(replicateResponse, HTTP_NOT_FOUND, BOOK_NOT_FOUND, null, "POST replicate 404");
                throw new AssertionError("Replication rejected with 404 BOOK_NOT_FOUND (worker does not hold book " + existingBookId + ")");
            } else if (replicateResponse.status() == HTTP_UNAVAILABLE) {
                assertProblem(replicateResponse, HTTP_UNAVAILABLE, DEPENDENCY_UNAVAILABLE, null, "POST replicate 503");
                assertEquals(RETRY_AFTER_VALUE, replicateResponse.header(RETRY_AFTER), "503 replicate carries Retry-After: 5");
                throw new AssertionError("Replication to target " + target + " failed with 503 DEPENDENCY_UNAVAILABLE");
            } else {
                throw new AssertionError("Unexpected HTTP " + replicateResponse.status() + " from POST replicate to " + target);
            }
        }
    }

    static String computeSha256(String header, String body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(header.getBytes(StandardCharsets.UTF_8));
            digest.update(body.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", exception);
        }
    }

    static long utf8ByteLength(String header, String body) {
        return (long) header.getBytes(StandardCharsets.UTF_8).length + body.getBytes(StandardCharsets.UTF_8).length;
    }

    private void assertProblem(
            CheckedClient.Response response, int expectedStatus, String expectedCode, String expectedParameter, String context) {
        assertStatus(expectedStatus, response, context);
        JsonNode body = requireObject(response, context);
        client.validator().validateProblem(body);
        assertEquals(expectedCode, body.path(CODE).asText(), "problem code of " + context);
        if (expectedParameter != null) {
            assertEquals(expectedParameter, body.path(PARAMETER).asText(), "problem parameter of " + context);
        }
    }

    private static JsonNode requireObject(CheckedClient.Response response, String context) {
        assertTrue(response.json() != null && response.json().isObject(), context + " returns a JSON object");
        return response.json();
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
