package org.ulpgc.tarantino.bench.freshness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.BookStatus;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.stream.StreamSupport;

/**
 * {@link FreshnessCluster} over HTTP: {@code /control/workers}, {@code /ingest} and {@code /index/status} through the
 * operational port of a gateway, and {@code /ready/query} and {@code /search} at each worker's own address (SPEC §6).
 * A request that fails, times out or gets an unreadable body reads as "not yet", so a poll simply asks again.
 */
public final class HttpFreshnessCluster implements FreshnessCluster {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    static final int SEARCH_LIMIT = 100;

    private static final int OK = 200;
    private static final int ACCEPTED = 202;
    private static final String HTTP = "http://";
    private static final String WORKERS_ROUTE = "/control/workers";
    private static final String READY_ROUTE = "/ready/query";
    private static final String INGEST_ROUTE = "/ingest/";
    private static final String STATUS_ROUTE = "/index/status/";
    private static final String SEARCH_ROUTE = "/search?q=%s&limit=%d";
    private static final String WORKERS = "workers";
    private static final String WORKER_ID = "worker_id";
    private static final String NODE = "node";
    private static final String HOST = "host";
    private static final String PORT = "port";
    private static final String ALIVE = "alive";
    private static final String STATUS = "status";
    private static final String RESULTS = "results";
    private static final String BOOK_ID = "book_id";

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    private final URI gateway;

    /** {@code gateway} is the operational port of a gateway, as {@code http://10.0.0.11:8081}. */
    public HttpFreshnessCluster(URI gateway) {
        this.gateway = gateway;
    }

    @Override
    public List<Backend> workers() {
        HttpResponse<String> response = get(gateway.resolve(WORKERS_ROUTE)).filter(answer -> answer.statusCode() == OK)
                .orElseThrow(() -> new IllegalStateException("GET " + WORKERS_ROUTE + " did not answer 200 at " + gateway));
        return StreamSupport.stream(json(response).path(WORKERS).spliterator(), false)
                .filter(worker -> worker.path(ALIVE).asBoolean())
                .map(worker -> new Backend(worker.path(WORKER_ID).asText(), worker.path(NODE).asText(),
                        URI.create(HTTP + worker.path(HOST).asText() + ":" + worker.path(PORT).asInt())))
                .toList();
    }

    @Override
    public boolean ready(Backend backend) {
        return get(backend.address().resolve(READY_ROUTE)).map(response -> response.statusCode() == OK).orElse(false);
    }

    @Override
    public boolean ingest(int bookId) {
        HttpRequest request = HttpRequest.newBuilder(gateway.resolve(INGEST_ROUTE + bookId))
                .timeout(REQUEST_TIMEOUT)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return send(request)
                .filter(response -> response.statusCode() == ACCEPTED)
                .map(response -> BookStatus.QUEUED.name().equals(json(response).path(STATUS).asText()))
                .orElse(false);
    }

    @Override
    public boolean published(int bookId) {
        return get(gateway.resolve(STATUS_ROUTE + bookId))
                .filter(response -> response.statusCode() == OK)
                .map(response -> BookStatus.PUBLISHED.name().equals(json(response).path(STATUS).asText()))
                .orElse(false);
    }

    @Override
    public boolean shows(Backend backend, String term, int bookId) {
        URI search = backend.address().resolve(SEARCH_ROUTE.formatted(URLEncoder.encode(term, StandardCharsets.UTF_8), SEARCH_LIMIT));
        return get(search)
                .filter(response -> response.statusCode() == OK)
                .map(response -> StreamSupport.stream(json(response).path(RESULTS).spliterator(), false)
                        .anyMatch(result -> result.path(BOOK_ID).asInt() == bookId))
                .orElse(false);
    }

    private Optional<HttpResponse<String>> get(URI uri) {
        return send(HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT).GET().build());
    }

    private Optional<HttpResponse<String>> send(HttpRequest request) {
        try {
            return Optional.of(client.send(request, HttpResponse.BodyHandlers.ofString()));
        } catch (IOException failed) {
            return Optional.empty();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private static JsonNode json(HttpResponse<String> response) {
        try {
            return TarantinoJson.mapper().readTree(response.body());
        } catch (IOException unreadable) {
            return MissingNode.getInstance();
        }
    }
}
