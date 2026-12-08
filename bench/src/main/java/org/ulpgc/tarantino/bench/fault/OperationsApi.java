package org.ulpgc.tarantino.bench.fault;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * What step 6 of a fault run asks the cluster (SPEC §6.5 and §6.8): {@code GET /index/status} and
 * {@code GET /control/status} through the operations port of a gateway, {@code GET /control/workers}, and the
 * {@code GET /ready/query} and {@code GET /internal/placement?gc=true} of each worker, straight to its host and port. A
 * route that does not answer {@code 200} fails the poll, which then counts the condition as unmet.
 */
final class OperationsApi {

    private static final int OK = 200;
    private static final String INDEX_STATUS = "/index/status";
    private static final String CONTROL_STATUS = "/control/status";
    private static final String CONTROL_WORKERS = "/control/workers";
    private static final String READY_QUERY = "/ready/query";
    private static final String PLACEMENT_AFTER_GC = "/internal/placement?gc=true";
    private static final String HTTP = "http://";
    private static final String QUERY_ROLE = "query";
    private static final String INDEX_VERSION_FIELD = "index_version";
    private static final String UNDER_REPLICATED_FIELD = "under_replicated";
    private static final String WORKERS_FIELD = "workers";
    private static final String ALIVE_FIELD = "alive";
    private static final String ROLES_ASSIGNED_FIELD = "roles_assigned";
    private static final String WORKER_ID_FIELD = "worker_id";
    private static final String HOST_FIELD = "host";
    private static final String PORT_FIELD = "port";
    private static final String READY_FIELD = "ready";

    private final URI operations;
    private final HttpClient client;
    private final Duration timeout;

    OperationsApi(URI operations, HttpClient client, Duration timeout) {
        this.operations = operations;
        this.client = client;
        this.timeout = timeout;
    }

    String indexVersion() {
        return get(operations.resolve(INDEX_STATUS)).path(INDEX_VERSION_FIELD).asText();
    }

    long underReplicated() {
        return get(operations.resolve(CONTROL_STATUS)).path(UNDER_REPLICATED_FIELD).asLong();
    }

    /** The alive workers {@code control} lists with the role {@code query} assigned. */
    List<QueryWorker> aliveQueryWorkers() {
        return aliveWorkerNodes()
                .filter(worker -> StreamSupport.stream(worker.path(ROLES_ASSIGNED_FIELD).spliterator(), false)
                        .anyMatch(role -> role.asText().equals(QUERY_ROLE)))
                .map(OperationsApi::queryWorker)
                .toList();
    }

    /** Every alive worker {@code control} lists, whatever its roles. */
    List<QueryWorker> aliveWorkers() {
        return aliveWorkerNodes().map(OperationsApi::queryWorker).toList();
    }

    /** What this worker holds, after a collection, as {@code GET /internal/placement?gc=true} answers it (SPEC §6.8). */
    JsonNode placement(QueryWorker worker) {
        return get(URI.create(HTTP + worker.host() + ":" + worker.port() + PLACEMENT_AFTER_GC));
    }

    private Stream<JsonNode> aliveWorkerNodes() {
        return StreamSupport.stream(get(operations.resolve(CONTROL_WORKERS)).path(WORKERS_FIELD).spliterator(), false)
                .filter(worker -> worker.path(ALIVE_FIELD).asBoolean());
    }

    private static QueryWorker queryWorker(JsonNode worker) {
        return new QueryWorker(worker.path(WORKER_ID_FIELD).asText(), worker.path(HOST_FIELD).asText(), worker.path(PORT_FIELD).asInt());
    }

    /** The index version this worker is ready on, or empty if it is not ready or does not answer. */
    Optional<String> readyOn(QueryWorker worker) {
        try {
            JsonNode readiness = get(URI.create(HTTP + worker.host() + ":" + worker.port() + READY_QUERY));
            return readiness.path(READY_FIELD).asBoolean() ? Optional.of(readiness.path(INDEX_VERSION_FIELD).asText()) : Optional.empty();
        } catch (UncheckedIOException e) {
            return Optional.empty();
        }
    }

    private JsonNode get(URI uri) {
        try {
            HttpResponse<String> response = client.send(HttpRequest.newBuilder(uri).timeout(timeout).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != OK) {
                throw new IOException("GET " + uri.getPath() + " answered " + response.statusCode());
            }
            return TarantinoJson.mapper().readTree(response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UncheckedIOException(new IOException("Interrupted asking " + uri, e));
        }
    }

    /** A worker of {@code GET /control/workers}, by its id and the address of its port 7000. */
    record QueryWorker(String workerId, String host, int port) {
    }
}
