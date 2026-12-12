package org.ulpgc.tarantino.bench.trial;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.roles.RoleNames;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.stream.StreamSupport;

/**
 * {@link ReadyCluster} over HTTP: {@code /control/workers} and {@code /index/status} through the operational port of a
 * gateway, and {@code /ready/query} and {@code /internal/placement} at each worker's own address (SPEC §6). A request
 * that fails, times out or gets an unreadable body reads as "not yet", so the wait simply asks again.
 */
final class HttpReadyCluster implements ReadyCluster {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    private static final int OK = 200;
    private static final String HTTP = "http://";
    private static final String WORKERS_ROUTE = "/control/workers";
    private static final String STATUS_ROUTE = "/index/status";
    private static final String READY_ROUTE = "/ready/query";
    private static final String PLACEMENT_ROUTE = "/internal/placement";
    private static final String WORKERS = "workers";
    private static final String WORKER_ID = "worker_id";
    private static final String HOST = "host";
    private static final String PORT = "port";
    private static final String ALIVE = "alive";
    private static final String ROLES_ACTIVE = "roles_active";
    private static final String INDEX_VERSION = "index_version";
    private static final String GRID = "grid";
    private static final String CLUSTER_SAFE = "cluster_safe";

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    private final URI gateway;

    /** {@code gateway} is the operational port of a gateway, as {@code http://10.0.0.11:8081}. */
    HttpReadyCluster(URI gateway) {
        this.gateway = gateway;
    }

    @Override
    public Optional<String> indexVersion() {
        return okBody(gateway.resolve(STATUS_ROUTE)).flatMap(HttpReadyCluster::indexVersionOf);
    }

    @Override
    public List<TrialWorker> workers() {
        return okBody(gateway.resolve(WORKERS_ROUTE))
                .map(body -> StreamSupport.stream(body.path(WORKERS).spliterator(), false)
                        .filter(worker -> worker.path(ALIVE).asBoolean())
                        .map(HttpReadyCluster::trialWorker)
                        .toList())
                .orElse(List.of());
    }

    @Override
    public Optional<String> readyOn(TrialWorker worker) {
        return okBody(worker.address().resolve(READY_ROUTE)).flatMap(HttpReadyCluster::indexVersionOf);
    }

    @Override
    public boolean clusterSafe(TrialWorker worker) {
        return okBody(worker.address().resolve(PLACEMENT_ROUTE))
                .map(placement -> placement.path(GRID))
                .map(grid -> grid.isNull() || grid.path(CLUSTER_SAFE).asBoolean())
                .orElse(false);
    }

    private static TrialWorker trialWorker(JsonNode worker) {
        boolean query = StreamSupport.stream(worker.path(ROLES_ACTIVE).spliterator(), false)
                .anyMatch(role -> RoleNames.QUERY.equals(role.asText()));
        return new TrialWorker(worker.path(WORKER_ID).asText(), query,
                URI.create(HTTP + worker.path(HOST).asText() + ":" + worker.path(PORT).asInt()));
    }

    private static Optional<String> indexVersionOf(JsonNode body) {
        JsonNode indexVersion = body.path(INDEX_VERSION);
        return indexVersion.isTextual() ? Optional.of(indexVersion.asText()) : Optional.empty();
    }

    private Optional<JsonNode> okBody(URI uri) {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT).GET().build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == OK ? Optional.of(json(response.body())) : Optional.empty();
        } catch (IOException failed) {
            return Optional.empty();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private static JsonNode json(String body) {
        try {
            return TarantinoJson.mapper().readTree(body);
        } catch (IOException unreadable) {
            return MissingNode.getInstance();
        }
    }
}
