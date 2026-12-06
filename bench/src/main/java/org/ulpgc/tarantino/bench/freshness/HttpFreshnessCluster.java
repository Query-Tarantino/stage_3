package org.ulpgc.tarantino.bench.freshness;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.BookStatus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.StreamSupport;

/**
 * {@link FreshnessCluster} over HTTP: {@code /control/workers}, {@code /ingest} and {@code /index/status} through the
 * operational port of a gateway, and {@code /ready/query} and {@code /search} at each worker's own address (SPEC §6).
 * A request that fails or times out reads as "not yet", so a poll simply asks again.
 */
public final class HttpFreshnessCluster implements FreshnessCluster {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    static final int SEARCH_LIMIT = 100;

    private static final int OK = 200;
    private static final Set<Integer> ACCEPTED = Set.of(OK, 202);
    private static final String HTTP = "http://";

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    private final URI gateway;

    /** {@code gateway} is the operational port of a gateway, as {@code http://10.0.0.11:8081}. */
    public HttpFreshnessCluster(URI gateway) {
        this.gateway = gateway;
    }

    @Override
    public List<Backend> workers() {
        JsonNode workers = json(get(gateway.resolve("/control/workers")).filter(response -> response.statusCode() == OK)
                .orElseThrow(() -> new IllegalStateException("GET /control/workers did not answer 200 at " + gateway)));
        return StreamSupport.stream(workers.path("workers").spliterator(), false)
                .filter(worker -> worker.path("alive").asBoolean())
                .map(worker -> new Backend(worker.path("worker_id").asText(), worker.path("node").asText(),
                        URI.create(HTTP + worker.path("host").asText() + ":" + worker.path("port").asInt())))
                .toList();
    }

    @Override
    public boolean ready(Backend backend) {
        return get(backend.address().resolve("/ready/query")).map(response -> response.statusCode() == OK).orElse(false);
    }

    @Override
    public void ingest(int bookId) {
        HttpRequest request = HttpRequest.newBuilder(gateway.resolve("/ingest/" + bookId))
                .timeout(REQUEST_TIMEOUT)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        int status = send(request).map(HttpResponse::statusCode)
                .orElseThrow(() -> new IllegalStateException("POST /ingest/" + bookId + " got no answer at " + gateway));
        if (!ACCEPTED.contains(status)) {
            throw new IllegalStateException("POST /ingest/" + bookId + " answered " + status + " at " + gateway);
        }
    }

    @Override
    public boolean published(int bookId) {
        return get(gateway.resolve("/index/status/" + bookId))
                .filter(response -> response.statusCode() == OK)
                .map(response -> BookStatus.PUBLISHED.name().equals(json(response).path("status").asText()))
                .orElse(false);
    }

    @Override
    public boolean shows(Backend backend, String term, int bookId) {
        URI search = backend.address().resolve("/search?q=" + URLEncoder.encode(term, StandardCharsets.UTF_8) + "&limit=" + SEARCH_LIMIT);
        return get(search)
                .filter(response -> response.statusCode() == OK)
                .map(response -> StreamSupport.stream(json(response).path("results").spliterator(), false)
                        .anyMatch(result -> result.path("book_id").asInt() == bookId))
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
            throw new UncheckedIOException("Unreadable body from " + response.uri(), unreadable);
        }
    }
}
