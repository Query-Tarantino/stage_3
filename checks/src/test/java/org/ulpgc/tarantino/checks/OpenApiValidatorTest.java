package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenApiValidatorTest {

    private static final String HEADER_CONTENT_TYPE = "Content-Type";
    private static final String HEADER_REQUEST_ID = "X-Request-Id";
    private static final String HEADER_WORKER = "X-Tarantino-Worker";
    private static final String HEADER_NODE = "X-Tarantino-Node";
    private static final String HEADER_INDEX_VERSION = "X-Tarantino-Index-Version";
    private static final String HEADER_COMPUTED_BY = "X-Tarantino-Computed-By";
    private static final String HEADER_RETRY_AFTER = "Retry-After";
    private static final String HEADER_LOCATION = "Location";
    private static final String SAMPLE_INDEX_VERSION = "g1-b28-3f2a9c1e";
    private static final String SAMPLE_SHA256 =
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private static OpenApiValidator validator;
    private static JsonNode openApiRoot;

    @BeforeAll
    static void setUp() throws IOException {
        Path openApiPath = findOpenApiPath();
        openApiRoot = new YAMLMapper().readTree(openApiPath.toFile());
        validator = new OpenApiValidator(openApiRoot);
    }

    private static Path findOpenApiPath() {
        List<Path> candidates = List.of(
                Paths.get("api/openapi.yaml"),
                Paths.get("../api/openapi.yaml"),
                Paths.get("../../api/openapi.yaml")
        );
        return candidates.stream()
                .filter(Files::exists)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Could not find api/openapi.yaml"));
    }

    private static Map<String, List<String>> publicOkHeaders() {
        return Map.of(
                HEADER_CONTENT_TYPE, List.of("application/json"),
                HEADER_REQUEST_ID, List.of("req-12345"),
                HEADER_WORKER, List.of("n1-w1"),
                HEADER_NODE, List.of("n1"),
                HEADER_INDEX_VERSION, List.of(SAMPLE_INDEX_VERSION)
        );
    }

    private static Map<String, List<String>> publicTracedOkHeaders(String computedBy) {
        Map<String, List<String>> headers = new LinkedHashMap<>(publicOkHeaders());
        headers.put(HEADER_COMPUTED_BY, List.of(computedBy));
        return headers;
    }

    private static Map<String, List<String>> publicProblemHeaders() {
        return Map.of(
                HEADER_CONTENT_TYPE, List.of("application/problem+json"),
                HEADER_REQUEST_ID, List.of("req-12345"),
                HEADER_WORKER, List.of("n1-w1"),
                HEADER_NODE, List.of("n1")
        );
    }

    @Test
    void verifiesOpenApi31AndSpec22Metadata() {
        assertEquals("3.1.0", openApiRoot.path("openapi").asText());
        assertEquals("2.2", openApiRoot.path("info").path("version").asText());
    }

    @Test
    void verifiesAllTwentyTwoStage3EndpointsAndNoLegacyRoutes() {
        Map<String, List<String>> expectedOperations = new LinkedHashMap<>();
        expectedOperations.put("/documents/{words}", List.of("get"));
        expectedOperations.put("/search", List.of("get"));
        expectedOperations.put("/books/{book_id}", List.of("get"));
        expectedOperations.put("/search/filters", List.of("get"));
        expectedOperations.put("/ingest/{book_id}", List.of("post"));
        expectedOperations.put("/ingest/status/{book_id}", List.of("get"));
        expectedOperations.put("/ingest/list", List.of("get"));
        expectedOperations.put("/index/update/{book_id}", List.of("post"));
        expectedOperations.put("/index/status/{book_id}", List.of("get"));
        expectedOperations.put("/index/rebuild", List.of("post"));
        expectedOperations.put("/index/status", List.of("get"));
        expectedOperations.put("/control/status", List.of("get"));
        expectedOperations.put("/control/workers", List.of("get"));
        expectedOperations.put("/control/workers/{worker_id}/roles", List.of("put"));
        expectedOperations.put("/health", List.of("get"));
        expectedOperations.put("/ready/query", List.of("get"));
        expectedOperations.put("/internal/documents/{book_id}", List.of("put", "get"));
        expectedOperations.put("/internal/documents/{book_id}/digest", List.of("get"));
        expectedOperations.put("/internal/documents/{book_id}/replicate", List.of("post"));
        expectedOperations.put("/internal/placement", List.of("get"));
        expectedOperations.put("/internal/time", List.of("get"));

        JsonNode paths = openApiRoot.path("paths");
        int operationCount = 0;
        for (Map.Entry<String, List<String>> entry : expectedOperations.entrySet()) {
            JsonNode pathItem = paths.get(entry.getKey());
            assertTrue(pathItem != null && pathItem.isObject(), "Missing path: " + entry.getKey());
            for (String method : entry.getValue()) {
                JsonNode operation = pathItem.get(method);
                assertTrue(operation != null && operation.isObject(),
                        "Missing operation " + method.toUpperCase() + " " + entry.getKey());
                assertTrue(operation.path("responses").has("500"),
                        "Missing 500 response on " + method.toUpperCase() + " " + entry.getKey());
                operationCount++;
            }
        }
        assertEquals(22, operationCount);
        assertEquals(expectedOperations.size(), paths.size());
        assertFalse(paths.has("/internal/download"));
        assertFalse(paths.has("/internal/index"));
        assertFalse(paths.has("/internal/snapshot/refresh"));
    }

    @Test
    void verifiesAllInternalJsonPointerRefsResolveCleanly() {
        List<String> refs = new ArrayList<>();
        collectRefs(openApiRoot, refs);
        assertFalse(refs.isEmpty());
        for (String ref : refs) {
            assertTrue(ref.startsWith("#/"), "External ref not expected: " + ref);
            JsonNode target = openApiRoot.at(ref.substring(1));
            assertFalse(target.isMissingNode(), "Broken $ref: " + ref);
        }
    }

    private static void collectRefs(JsonNode node, List<String> refs) {
        if (node.isObject()) {
            node.properties().forEach(entry -> {
                if ("$ref".equals(entry.getKey()) && entry.getValue().isTextual()) {
                    refs.add(entry.getValue().asText());
                } else {
                    collectRefs(entry.getValue(), refs);
                }
            });
        } else if (node.isArray()) {
            node.forEach(item -> collectRefs(item, refs));
        }
    }

    @Test
    void verifiesStage3SchemasAndEnums() {
        JsonNode schemas = openApiRoot.path("components").path("schemas");
        List<String> requiredSchemas = List.of(
                "IndexDesign", "RoleName", "BookStatus", "BookErrorCode", "RebuildStatus",
                "ProblemCode", "HealthDependency", "ReadinessReason", "IndexVersion", "Sha256",
                "BookState", "SearchResponse", "SearchResult", "Book", "SearchFilters",
                "IngestList", "Rebuild", "IndexStatus", "ControlStatus", "WorkersList",
                "WorkerSummary", "AssignRolesRequest", "Health", "ReadinessStatus",
                "DocumentUpload", "StoredDocument", "DocumentDigest", "ReplicateRequest",
                "Placement", "LocalPlacement", "GridPlacement", "TermPlacement",
                "ProcessTime", "Problem", "BookTask", "BatchPublished"
        );
        for (String schemaName : requiredSchemas) {
            assertTrue(schemas.has(schemaName), "Missing schema: " + schemaName);
        }
        assertEquals(
                Set.of("MISSING_PARAMETER", "INVALID_PARAMETER", "BOOK_NOT_FOUND",
                        "WORKER_NOT_FOUND", "NOT_DOWNLOADED", "NOT_READY", "DEPENDENCY_UNAVAILABLE"),
                enumValues(schemas.path("ProblemCode"))
        );
        assertEquals(
                Set.of("NOT_FOUND", "MISSING_MARKERS", "NETWORK_ERROR",
                        "STORAGE_ERROR", "LEASE_EXPIRED", "NOT_IN_DATALAKE", "DOCUMENT_UNAVAILABLE"),
                enumValues(schemas.path("BookErrorCode"))
        );
        assertEquals(Set.of("mongo", "hazelcast"), enumValues(schemas.path("HealthDependency")));
        assertEquals(
                Set.of("role_not_active", "loading", "lagging", "grid_not_joined", "grid_degraded"),
                enumValues(schemas.path("ReadinessReason"))
        );
    }

    private static Set<String> enumValues(JsonNode schemaNode) {
        return StreamSupport.stream(schemaNode.path("enum").spliterator(), false)
                .map(JsonNode::asText)
                .collect(java.util.stream.Collectors.toSet());
    }

    @Test
    void verifiesComputedByDeclaredOnlyOnPublic200Responses() {
        List<String> publicPaths = List.of("/documents/{words}", "/search", "/books/{book_id}", "/search/filters");
        for (String path : publicPaths) {
            JsonNode responses = openApiRoot.path("paths").path(path).path("get").path("responses");
            JsonNode okHeaders = resolveResponse(responses.path("200")).path("headers");
            assertTrue(okHeaders.has(HEADER_COMPUTED_BY), "Missing X-Tarantino-Computed-By on 200 " + path);
            JsonNode computedByDef = resolveNode(okHeaders.path(HEADER_COMPUTED_BY));
            assertFalse(computedByDef.path("required").asBoolean(true),
                    "X-Tarantino-Computed-By must be optional on 200 " + path);
            for (String errorStatus : List.of("400", "404", "500", "503")) {
                if (responses.has(errorStatus)) {
                    JsonNode errorHeaders = resolveResponse(responses.path(errorStatus)).path("headers");
                    assertFalse(errorHeaders.has(HEADER_COMPUTED_BY),
                            "X-Tarantino-Computed-By must be omitted on " + errorStatus + " " + path);
                }
            }
        }
    }

    private static JsonNode resolveResponse(JsonNode node) {
        return resolveNode(node);
    }

    private static JsonNode resolveNode(JsonNode node) {
        if (node != null && node.has("$ref")) {
            return openApiRoot.at(node.get("$ref").asText().substring(1));
        }
        return node;
    }

    @Test
    void validatesValidSearchResponseWithoutAndWithTraceHeader() {
        String body = """
                {
                  "query": "pride",
                  "filters": {},
                  "total": 1,
                  "offset": 0,
                  "limit": 20,
                  "results": [
                    {
                      "book_id": 1342,
                      "title": "Pride and Prejudice",
                      "author": "Jane Austen",
                      "language": "en",
                      "year": 1998
                    }
                  ]
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse("GET", "/search?q=pride", 200, publicOkHeaders(), body));
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/search?q=pride", 200, publicTracedOkHeaders("n1-w1,n3-w1"), body));
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/documents/pride+prejudice", 200, publicOkHeaders(), body));
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/documents/pride+prejudice", 200, publicTracedOkHeaders("n1-w1"), body));
    }

    @Test
    void failsWhenPublicSearchResponseMissesOrMalformsRequiredStage3Headers() {
        String body = """
                {
                  "query": "pride",
                  "filters": {},
                  "total": 0,
                  "offset": 0,
                  "limit": 20,
                  "results": []
                }
                """;
        Map<String, List<String>> missingIndexVersion = Map.of(
                HEADER_CONTENT_TYPE, List.of("application/json"),
                HEADER_REQUEST_ID, List.of("req-12345"),
                HEADER_WORKER, List.of("n1-w1"),
                HEADER_NODE, List.of("n1")
        );
        assertThrows(AssertionError.class,
                () -> validator.validateResponse("GET", "/search?q=pride", 200, missingIndexVersion, body));

        Map<String, List<String>> badIndexVersion = Map.of(
                HEADER_CONTENT_TYPE, List.of("application/json"),
                HEADER_REQUEST_ID, List.of("req-12345"),
                HEADER_WORKER, List.of("n1-w1"),
                HEADER_NODE, List.of("n1"),
                HEADER_INDEX_VERSION, List.of("invalid-version")
        );
        assertThrows(AssertionError.class,
                () -> validator.validateResponse("GET", "/search?q=pride", 200, badIndexVersion, body));
    }

    @Test
    void validatesValidBookDetailsAndFiltersResponses() {
        String bookBody = """
                {
                  "book_id": 1342,
                  "title": "Pride and Prejudice",
                  "author": "Jane Austen",
                  "language": "en",
                  "languages": [
                    "en"
                  ],
                  "year": 1998,
                  "original_year": null
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse("GET", "/books/1342", 200, publicOkHeaders(), bookBody));

        String filtersBody = """
                {
                  "languages": [
                    {"code": "en", "name": "English", "books": 2380},
                    {"code": "fr", "name": "French", "books": 95}
                  ],
                  "years": {"min": 1971, "max": 2026},
                  "total_books": 2800
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/search/filters", 200, publicOkHeaders(), filtersBody));
    }

    @Test
    void validatesPublicBookNotFoundAndServiceUnavailableResponses() {
        String notFoundBody = """
                {
                  "type": "about:blank",
                  "title": "Not Found",
                  "status": 404,
                  "code": "BOOK_NOT_FOUND",
                  "detail": "book 9999 is not in the index state"
                }
                """;
        Map<String, List<String>> notFoundHeaders = Map.of(
                HEADER_CONTENT_TYPE, List.of("application/problem+json"),
                HEADER_REQUEST_ID, List.of("req-404"),
                HEADER_WORKER, List.of("n1-w1"),
                HEADER_NODE, List.of("n1"),
                HEADER_INDEX_VERSION, List.of(SAMPLE_INDEX_VERSION)
        );
        assertDoesNotThrow(() -> validator.validateResponse("GET", "/books/9999", 404, notFoundHeaders, notFoundBody));

        String notReadyBody = """
                {
                  "type": "about:blank",
                  "title": "Service Unavailable",
                  "status": 503,
                  "code": "NOT_READY",
                  "detail": "query role is not ready"
                }
                """;
        Map<String, List<String>> worker503Headers = Map.of(
                HEADER_CONTENT_TYPE, List.of("application/problem+json"),
                HEADER_RETRY_AFTER, List.of("5"),
                HEADER_REQUEST_ID, List.of("req-503"),
                HEADER_WORKER, List.of("n1-w1"),
                HEADER_NODE, List.of("n1")
        );
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/search?q=pride", 503, worker503Headers, notReadyBody));

        String gateway503Body = """
                {
                  "type": "about:blank",
                  "title": "Service Unavailable",
                  "status": 503,
                  "code": "DEPENDENCY_UNAVAILABLE",
                  "detail": "No upstream instance is available"
                }
                """;
        Map<String, List<String>> gateway503Headers = Map.of(
                HEADER_CONTENT_TYPE, List.of("application/problem+json"),
                HEADER_RETRY_AFTER, List.of("5"),
                HEADER_REQUEST_ID, List.of("req-gw-503")
        );
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/documents/pride", 503, gateway503Headers, gateway503Body));

        Map<String, List<String>> missingRetryAfter = Map.of(
                HEADER_CONTENT_TYPE, List.of("application/problem+json"),
                HEADER_REQUEST_ID, List.of("req-gw-503")
        );
        assertThrows(AssertionError.class, () -> validator.validateResponse(
                "GET", "/search?q=pride", 503, missingRetryAfter, gateway503Body));
    }

    @Test
    void failsOnAdditionalProperties() {
        String body = """
                {
                  "query": "pride",
                  "filters": {},
                  "total": 1,
                  "offset": 0,
                  "limit": 20,
                  "results": [],
                  "unexpected_extra_field": true
                }
                """;
        assertThrows(AssertionError.class,
                () -> validator.validateResponse("GET", "/search?q=pride", 200, publicOkHeaders(), body));
    }

    @Test
    void failsOnMinimumViolation() {
        String body = """
                {
                  "query": "pride",
                  "filters": {},
                  "total": 1,
                  "offset": -1,
                  "limit": 20,
                  "results": []
                }
                """;
        assertThrows(AssertionError.class,
                () -> validator.validateResponse("GET", "/search?q=pride", 200, publicOkHeaders(), body));
    }

    @Test
    void failsOnMaximumViolation() {
        String body = """
                {
                  "query": "pride",
                  "filters": {},
                  "total": 1,
                  "offset": 0,
                  "limit": 101,
                  "results": []
                }
                """;
        assertThrows(AssertionError.class,
                () -> validator.validateResponse("GET", "/search?q=pride", 200, publicOkHeaders(), body));
    }

    @Test
    void failsOnMinItemsViolationAndLegacyHealthDependencies() {
        Map<String, List<String>> headers = Map.of(
                HEADER_CONTENT_TYPE, List.of("application/json"),
                HEADER_RETRY_AFTER, List.of("5")
        );
        assertThrows(AssertionError.class, () -> validator.validateResponse(
                "GET", "/health", 503, headers, "{\"status\":\"DOWN\",\"down\":[]}"));
        assertThrows(AssertionError.class, () -> validator.validateResponse(
                "GET", "/health", 503, headers, "{\"status\":\"DOWN\",\"down\":[\"activemq\"]}"));
        assertThrows(AssertionError.class, () -> validator.validateResponse(
                "GET", "/health", 503, headers, "{\"status\":\"DOWN\",\"down\":[\"snapshot\"]}"));
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/health", 503, headers, "{\"status\":\"DOWN\",\"down\":[\"mongo\",\"hazelcast\"]}"));
    }

    @Test
    void failsOnMaxItemsViolation() {
        List<String> items = IntStream.range(0, 101)
                .mapToObj(index -> "{\"book_id\": 1, \"title\": null, \"author\": null, \"language\": null, \"year\": null}")
                .toList();
        String body = "{\"query\":\"q\",\"filters\":{},\"total\":101,\"offset\":0,\"limit\":100,\"results\":["
                + String.join(",", items) + "]}";
        assertThrows(AssertionError.class,
                () -> validator.validateResponse("GET", "/search?q=q", 200, publicOkHeaders(), body));
    }

    @Test
    void failsOnPatternMismatch() {
        String body = """
                {
                  "query": "pride",
                  "filters": {},
                  "total": 1,
                  "offset": 0,
                  "limit": 20,
                  "results": [
                    {
                      "book_id": 1342,
                      "title": "Pride and Prejudice",
                      "author": "Jane Austen",
                      "language": "english",
                      "year": 1998
                    }
                  ]
                }
                """;
        assertThrows(AssertionError.class,
                () -> validator.validateResponse("GET", "/search?q=pride", 200, publicOkHeaders(), body));
    }

    @Test
    void validatesIngestAcceptedWithLocation() {
        String body = """
                {
                  "book_id": 1342,
                  "status": "QUEUED",
                  "attempts": 0,
                  "last_error": null,
                  "updated_at": "2026-11-21T10:00:00Z"
                }
                """;
        Map<String, List<String>> headers = Map.of(
                HEADER_CONTENT_TYPE, List.of("application/json"),
                HEADER_LOCATION, List.of("/ingest/status/1342")
        );
        assertDoesNotThrow(() -> validator.validateResponse("POST", "/ingest/1342", 202, headers, body));
    }

    @Test
    void failsWhenRequiredHeaderIsMissing() {
        String body = """
                {
                  "book_id": 1342,
                  "status": "QUEUED",
                  "attempts": 0,
                  "last_error": null,
                  "updated_at": "2026-11-21T10:00:00Z"
                }
                """;
        Map<String, List<String>> headers = Map.of(HEADER_CONTENT_TYPE, List.of("application/json"));
        assertThrows(AssertionError.class, () -> validator.validateResponse("POST", "/ingest/1342", 202, headers, body));
    }

    @Test
    void validatesProblemDetailsErrorResponse() {
        String body = """
                {
                  "type": "about:blank",
                  "title": "Bad Request",
                  "status": 400,
                  "code": "INVALID_PARAMETER",
                  "parameter": "limit",
                  "detail": "limit must be between 1 and 100"
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/search?q=pride&limit=0", 400, publicProblemHeaders(), body));
    }

    @Test
    void failsOnUndeclaredStatusCode() {
        assertThrows(AssertionError.class,
                () -> validator.validateResponse("GET", "/search?q=pride", 418, publicOkHeaders(), "{}"));
    }

    @Test
    void validatesGatewayNotFoundProblemDetails() {
        String body = """
                {
                  "type": "about:blank",
                  "title": "Not Found",
                  "status": 404,
                  "detail": "The requested path does not exist"
                }
                """;
        JsonNode jsonNode = assertDoesNotThrow(() -> TarantinoJson.mapper().readTree(body));
        assertDoesNotThrow(() -> validator.validateProblem(jsonNode));
        assertFalse(jsonNode.has("code"));
    }

    @Test
    void validatesReadinessReadyAndNotReadyResponses() {
        Map<String, List<String>> jsonHeaders = Map.of(HEADER_CONTENT_TYPE, List.of("application/json"));
        String readyBody = """
                {
                  "ready": true,
                  "worker_id": "n1-w1",
                  "node": "n1",
                  "design": "local",
                  "generation": 1,
                  "index_version": "g1-b28-3f2a9c1e",
                  "books": 2800,
                  "lag_seconds": 0,
                  "reasons": []
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse("GET", "/ready/query", 200, jsonHeaders, readyBody));

        String loadingBody = """
                {
                  "ready": false,
                  "worker_id": "n1-w1",
                  "node": "n1",
                  "design": "grid",
                  "generation": null,
                  "index_version": null,
                  "books": 0,
                  "lag_seconds": 0,
                  "reasons": ["loading", "grid_not_joined"]
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse("GET", "/ready/query", 503, jsonHeaders, loadingBody));

        String invalid503EmptyReasons = """
                {
                  "ready": false,
                  "worker_id": "n1-w1",
                  "node": "n1",
                  "design": "grid",
                  "generation": 1,
                  "index_version": "g1-b28-3f2a9c1e",
                  "books": 2800,
                  "lag_seconds": 0,
                  "reasons": []
                }
                """;
        assertThrows(AssertionError.class,
                () -> validator.validateResponse("GET", "/ready/query", 503, jsonHeaders, invalid503EmptyReasons));
    }

    @Test
    void validatesStage3OperationalResponses() {
        Map<String, List<String>> jsonHeaders = Map.of(HEADER_CONTENT_TYPE, List.of("application/json"));
        Map<String, List<String>> problemHeaders = Map.of(HEADER_CONTENT_TYPE, List.of("application/problem+json"));

        String indexStatusNullSize = """
                {
                  "design": "grid",
                  "generation": 1,
                  "index_version": "g1-b28-3f2a9c1e",
                  "books_indexed": 2800,
                  "batches_published": 28,
                  "last_update": "2026-11-21T10:06:00Z",
                  "index_size_mb": null,
                  "degraded": true,
                  "rebuild": {
                    "target_generation": 2,
                    "status": "RUNNING",
                    "books_pending": 1200
                  }
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/index/status", 200, jsonHeaders, indexStatusNullSize));

        String controlStatus = """
                {
                  "design": "local",
                  "generation": 1,
                  "leader": "control-n1",
                  "books": {
                    "QUEUED": 10,
                    "DOWNLOADING": 8,
                    "DOWNLOADED": 0,
                    "INDEXING": 100,
                    "PUBLISHED": 2680,
                    "FAILED": 2
                  },
                  "queues": {
                    "books-to-download": 10,
                    "books-to-index": 0
                  },
                  "workers_alive": 4,
                  "under_replicated": 0,
                  "last_reconciliation": "2026-11-21T10:06:30Z"
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/control/status", 200, jsonHeaders, controlStatus));

        String workerSummary = """
                {
                  "worker_id": "n1-w1",
                  "node": "n1",
                  "host": "10.0.0.11",
                  "port": 7000,
                  "alive": true,
                  "roles_assigned": ["crawler", "query"],
                  "roles_active": ["crawler", "indexer", "query"],
                  "assignment": 2,
                  "started_at": "2026-11-21T10:00:00Z",
                  "heartbeat_at": "2026-11-21T10:06:31Z"
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/control/workers", 200, jsonHeaders, "{\"workers\":[" + workerSummary + "]}"));
        assertDoesNotThrow(() -> validator.validateResponse(
                "PUT", "/control/workers/n1-w1/roles", 200, jsonHeaders, workerSummary));

        String workerNotFound = """
                {
                  "type": "about:blank",
                  "title": "Not Found",
                  "status": 404,
                  "code": "WORKER_NOT_FOUND",
                  "detail": "Worker n9-w1 was not found"
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse(
                "PUT", "/control/workers/n9-w1/roles", 404, problemHeaders, workerNotFound));
    }

    @Test
    void validatesStage3InternalDocumentPlacementAndTimeResponses() {
        Map<String, List<String>> jsonHeaders = Map.of(HEADER_CONTENT_TYPE, List.of("application/json"));

        String digestBody = """
                {
                  "book_id": 1342,
                  "node": "n3",
                  "sha256": "%s",
                  "bytes": 726114
                }
                """.formatted(SAMPLE_SHA256);
        assertDoesNotThrow(() -> validator.validateResponse(
                "PUT", "/internal/documents/1342", 201, jsonHeaders, digestBody));
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/internal/documents/1342/digest", 200, jsonHeaders, digestBody));
        assertDoesNotThrow(() -> validator.validateResponse(
                "POST", "/internal/documents/1342/replicate", 200, jsonHeaders, digestBody));

        Map<String, List<String>> problemHeaders = Map.of(HEADER_CONTENT_TYPE, List.of("application/problem+json"));
        String badTargetBody = """
                {
                  "type": "about:blank",
                  "title": "Bad Request",
                  "status": 400,
                  "code": "INVALID_PARAMETER",
                  "parameter": "target",
                  "detail": "Target node n9 has no alive worker"
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse(
                "POST", "/internal/documents/1342/replicate", 400, problemHeaders, badTargetBody));

        String storedDocument = """
                {
                  "book_id": 1342,
                  "header": "Title: Pride and Prejudice",
                  "body": "It is a truth universally acknowledged...",
                  "sha256": "%s"
                }
                """.formatted(SAMPLE_SHA256);
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/internal/documents/1342", 200, jsonHeaders, storedDocument));

        String gridPlacement = """
                {
                  "worker_id": "n3-w1",
                  "node": "n3",
                  "design": "grid",
                  "index_version": "g1-b28-3f2a9c1e",
                  "heap_used_mb": 812.5,
                  "documents": 1411,
                  "document_bytes": 571204113,
                  "local": null,
                  "grid": {
                    "members": ["n1-w1", "n2-w1", "n3-w1", "n4-w1"],
                    "partitions_owned": 68,
                    "entries_owned": 702311,
                    "entries_backup": 699845,
                    "metadata_owned": 700,
                    "metadata_backup": 700,
                    "owned_cost_mb": 96.2,
                    "backup_cost_mb": 95.8,
                    "published_entries_owned": 702311,
                    "published_postings_owned": 4551220,
                    "published_metadata_owned": 700
                  },
                  "term": {
                    "term": "love",
                    "partition": 113,
                    "owner": "n3-w1"
                  }
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/internal/placement?term=love", 200, jsonHeaders, gridPlacement));

        String gridPlacementNullSnapshot = """
                {
                  "worker_id": "n3-w1",
                  "node": "n3",
                  "design": "grid",
                  "index_version": null,
                  "heap_used_mb": 410.0,
                  "documents": 0,
                  "document_bytes": 0,
                  "local": null,
                  "grid": {
                    "members": ["n3-w1"],
                    "partitions_owned": 271,
                    "entries_owned": 0,
                    "entries_backup": 0,
                    "metadata_owned": 0,
                    "metadata_backup": 0,
                    "owned_cost_mb": 0.0,
                    "backup_cost_mb": 0.0,
                    "published_entries_owned": null,
                    "published_postings_owned": null,
                    "published_metadata_owned": null
                  }
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/internal/placement", 200, jsonHeaders, gridPlacementNullSnapshot));

        String localPlacement = """
                {
                  "worker_id": "n1-w1",
                  "node": "n1",
                  "design": "local",
                  "index_version": "g1-b28-3f2a9c1e",
                  "heap_used_mb": 640.2,
                  "documents": 1400,
                  "document_bytes": 565100220,
                  "local": {
                    "batches": 28,
                    "entries": 2809440,
                    "postings": 18204881,
                    "books": 2800
                  },
                  "grid": null
                }
                """;
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/internal/placement?gc=true", 200, jsonHeaders, localPlacement));

        String invalidDraftPlacement = """
                {
                  "worker_id": "n3-w1",
                  "node": "n3",
                  "design": "grid",
                  "index_version": "g1-b28-3f2a9c1e",
                  "heap_used_mb": 812.5,
                  "documents": 1411,
                  "document_bytes": 571204113,
                  "local": null,
                  "grid": {
                    "members": ["n3-w1"],
                    "partitions_owned": 68,
                    "partitions_backup": 68,
                    "entries_owned": 0,
                    "entries_backup": 0,
                    "metadata_owned": 0,
                    "metadata_backup": 0,
                    "owned_cost_mb": 0.0,
                    "backup_cost_mb": 0.0,
                    "published_entries_owned": 0,
                    "published_postings_owned": 0,
                    "published_metadata_owned": 0
                  }
                }
                """;
        assertThrows(AssertionError.class, () -> validator.validateResponse(
                "GET", "/internal/placement", 200, jsonHeaders, invalidDraftPlacement));

        String processTime = "{\"now\": \"2026-11-21T10:05:02.481Z\"}";
        assertDoesNotThrow(() -> validator.validateResponse(
                "GET", "/internal/time", 200, jsonHeaders, processTime));
    }

    @Test
    void verifiesExpectedJsonStructureAndSchemas() throws IOException {
        Path expectedPath = findFile("expected.json");
        JsonNode root = TarantinoJson.mapper().readTree(expectedPath.toFile());
        assertTrue(root.has("total_books"));
        assertEquals(20, root.get("total_books").asInt());
        assertTrue(root.has("sample_ids") && root.get("sample_ids").isArray());
        assertEquals(20, root.get("sample_ids").size());

        assertTrue(root.has("searches") && root.get("searches").isObject());
        JsonNode searches = root.get("searches");
        List<String> requiredCases = List.of(
                "single_word", "multi_word", "filter_author", "filter_language",
                "filter_language_de", "filter_language_fr", "filter_language_zz",
                "filter_year", "combined_filter", "pagination_page0", "pagination_page1",
                "pagination_large_offset", "stopwords_only", "empty_results"
        );
        requiredCases.forEach(testCase -> {
            assertTrue(searches.has(testCase), "Missing search case: " + testCase);
            JsonNode caseNode = searches.get(testCase);
            assertTrue(caseNode.has("path"));
            assertTrue(caseNode.has("total"));
            assertTrue(caseNode.has("book_ids") && caseNode.get("book_ids").isArray());
        });

        assertTrue(root.has("books") && root.get("books").isObject());
        JsonNode books = root.get("books");
        assertEquals(20, books.size());
        StreamSupport.stream(root.get("sample_ids").spliterator(), false).forEach(idNode -> {
            String bookId = String.valueOf(idNode.asInt());
            assertTrue(books.has(bookId), "Missing book metadata for " + bookId);
            JsonNode book = books.get(bookId);
            assertTrue(book.has("book_id"));
            assertTrue(book.has("title"));
            assertTrue(book.has("author"));
            assertTrue(book.has("language"));
            assertTrue(book.has("languages"));
            assertTrue(book.has("year"));
            assertTrue(book.has("original_year"));
        });
    }

    private static Path findFile(String relativePath) {
        List<Path> candidates = relativePath.endsWith("expected.json")
                ? List.of(
                        Paths.get("expected.json"),
                        Paths.get("checks/expected.json"),
                        Paths.get("check/expected.json"),
                        Paths.get("../checks/expected.json"),
                        Paths.get("../check/expected.json")
                )
                : List.of(
                        Paths.get(relativePath),
                        Paths.get("../" + relativePath),
                        Paths.get("../../" + relativePath)
                );
        return candidates.stream()
                .filter(Files::exists)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Could not find file: " + relativePath));
    }
}
