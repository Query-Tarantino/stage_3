package org.ulpgc.tarantino.bench.integrity;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.WorkerAddress;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/** A {@code GET} on one worker's port within {@code TARANTINO_PEER_TIMEOUT_SECONDS}, empty when it does not answer. */
final class WorkerRequests {

    private final HttpClient client;
    private final Duration timeout;

    WorkerRequests(HttpClient client, Duration timeout) {
        this.client = client;
        this.timeout = timeout;
    }

    Optional<Answer> get(WorkerAddress worker, String path) {
        URI uri = URI.create("http://%s:%d%s".formatted(worker.host(), worker.port(), path));
        try {
            HttpResponse<String> response = client.send(HttpRequest.newBuilder(uri).timeout(timeout).build(),
                    HttpResponse.BodyHandlers.ofString());
            return Optional.of(new Answer(response.statusCode(), response.body()));
        } catch (IOException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** A worker's status code and body. */
    record Answer(int status, String body) {

        static final int OK = 200;
        static final int NOT_FOUND = 404;

        JsonNode json() {
            try {
                return TarantinoJson.mapper().readTree(body);
            } catch (IOException e) {
                return TarantinoJson.mapper().missingNode();
            }
        }
    }
}
