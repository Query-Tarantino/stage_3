package org.ulpgc.tarantino.bench.roles;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.http.SearchHeaders;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * What {@code role-rotation} asks the cluster (SPEC §6.1, §6.5 and §13.4): the workers of {@code GET /control/workers},
 * {@code PUT /control/workers/{worker_id}/roles} and {@code POST /ingest/{book_id}} through the operations port of a
 * gateway, {@code GET /index/status} for the published index version, and {@code GET /documents/{words}} through its
 * public port, with {@code X-Tarantino-Trace: 1} for the searches that count.
 */
final class ClusterRoles {

    static final String TRACE_HEADER = "X-Tarantino-Trace";

    private static final String TRACE_ON = "1";
    private static final int OK = 200;
    private static final Set<Integer> INGEST_ACCEPTED = Set.of(200, 202);
    private static final String CONTROL_WORKERS = "/control/workers";
    private static final String INDEX_STATUS = "/index/status";
    private static final String INDEX_VERSION_FIELD = "index_version";
    private static final String ROLES = "/roles";
    private static final String INGEST = "/ingest/";
    private static final String DOCUMENTS = "/documents/";
    private static final String WORDS_SEPARATOR = "+";
    private static final String WORKERS_FIELD = "workers";
    private static final String ALIVE_FIELD = "alive";
    private static final String WORKER_ID_FIELD = "worker_id";
    private static final String NODE_FIELD = "node";
    private static final String ROLES_ACTIVE_FIELD = "roles_active";
    private static final String ROLES_FIELD = "roles";
    private static final String JSON = "application/json";
    private static final String CONTENT_TYPE = "Content-Type";

    private final URI operations;
    private final URI publicApi;
    private final HttpClient client;
    private final Duration timeout;

    ClusterRoles(URI operations, URI publicApi, HttpClient client, Duration timeout) {
        this.operations = operations;
        this.publicApi = publicApi;
        this.client = client;
        this.timeout = timeout;
    }

    List<ListedWorker> aliveWorkers() {
        HttpResponse<String> response = send(HttpRequest.newBuilder(operations.resolve(CONTROL_WORKERS)).GET());
        return StreamSupport.stream(body(requireStatus(response, Set.of(OK))).path(WORKERS_FIELD).spliterator(), false)
                .filter(worker -> worker.path(ALIVE_FIELD).asBoolean())
                .map(worker -> new ListedWorker(worker.path(WORKER_ID_FIELD).asText(), worker.path(NODE_FIELD).asText(),
                        StreamSupport.stream(worker.path(ROLES_ACTIVE_FIELD).spliterator(), false).map(JsonNode::asText).toList()))
                .toList();
    }

    void assign(String workerId, List<String> roles) {
        String body = TarantinoJson.write(Map.of(ROLES_FIELD, roles));
        requireStatus(send(HttpRequest.newBuilder(operations.resolve(CONTROL_WORKERS + "/" + workerId + ROLES))
                .header(CONTENT_TYPE, JSON).PUT(HttpRequest.BodyPublishers.ofString(body))), Set.of(OK));
    }

    void ingest(int bookId) {
        requireStatus(send(HttpRequest.newBuilder(operations.resolve(INGEST + bookId)).POST(HttpRequest.BodyPublishers.noBody())),
                INGEST_ACCEPTED);
    }

    /** The status of the traced search for these words, joined with {@code +} as the load generator sends them. */
    int search(String query) {
        return send(HttpRequest.newBuilder(publicApi.resolve(DOCUMENTS + words(query))).header(TRACE_HEADER, TRACE_ON).GET()).statusCode();
    }

    /** The {@code index_version} of {@code GET /index/status}: what every instance serves once it loaded the published batches. */
    String publishedIndexVersion() {
        return body(requireStatus(send(HttpRequest.newBuilder(operations.resolve(INDEX_STATUS)).GET()), Set.of(OK))).path(INDEX_VERSION_FIELD).asText();
    }

    /**
     * Whether an untraced search for these words, which leaves no evidence in the matrix, answers {@code 200} from
     * {@code workerId} on {@code indexVersion} through the gateway (SPEC §6.3).
     */
    boolean servedBy(String query, String workerId, String indexVersion) {
        HttpResponse<String> answer = send(HttpRequest.newBuilder(publicApi.resolve(DOCUMENTS + words(query))).GET());
        return answer.statusCode() == OK
                && answer.headers().firstValue(SearchHeaders.WORKER).filter(workerId::equals).isPresent()
                && answer.headers().firstValue(SearchHeaders.INDEX_VERSION).filter(indexVersion::equals).isPresent();
    }

    private static String words(String query) {
        return Arrays.stream(query.strip().split("\\s+"))
                .map(word -> URLEncoder.encode(word, StandardCharsets.UTF_8))
                .collect(Collectors.joining(WORDS_SEPARATOR));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) {
        try {
            return client.send(request.timeout(timeout).build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UncheckedIOException(new IOException("Interrupted", e));
        }
    }

    private static HttpResponse<String> requireStatus(HttpResponse<String> response, Set<Integer> expected) {
        if (!expected.contains(response.statusCode())) {
            throw new UncheckedIOException(new IOException(response.request().method() + " " + response.uri().getPath()
                    + " answered " + response.statusCode() + ": " + response.body()));
        }
        return response;
    }

    private static JsonNode body(HttpResponse<String> response) {
        try {
            return TarantinoJson.mapper().readTree(response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** An alive worker of {@code GET /control/workers}, with the roles it reports as running. */
    record ListedWorker(String workerId, String node, List<String> rolesActive) {
    }
}
