package org.ulpgc.tarantino.control.adapters.http;

import com.fasterxml.jackson.databind.JsonNode;

import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.control.model.ReplicationOutcome;
import org.ulpgc.tarantino.control.ports.DocumentReplicator;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * The {@code replicate} route of a worker over HTTP (SPEC §6.8). The worker spends up to {@code TARANTINO_PEER_TIMEOUT_SECONDS}
 * on its own copy to the target, so this waits one second more, and a copy that lands near that limit is still recorded.
 */
public class HttpDocumentReplicator implements DocumentReplicator {

    private static final String TARGET = "target";
    private static final String CONTENT_TYPE = "Content-Type";
    private static final String JSON = "application/json";
    private static final int COPIED = 200;
    private static final int TARGET_WITHOUT_WORKER = 400;
    private static final int NOT_HELD = 404;
    private static final Duration BEYOND_THE_WORKERS_COPY = Duration.ofSeconds(1);

    private final HttpClient client;
    private final Duration timeout;

    public HttpDocumentReplicator(HttpClient client, Duration peerTimeout) {
        this.client = client;
        this.timeout = peerTimeout.plus(BEYOND_THE_WORKERS_COPY);
    }

    @Override
    public ReplicationOutcome replicate(WorkerAddress holder, int bookId, String targetNode, String sha256) {
        try {
            HttpResponse<String> reply = client.send(request(holder, bookId, targetNode), HttpResponse.BodyHandlers.ofString());
            if (reply.statusCode() != COPIED) return outcome(reply.statusCode());
            try {
                var copy = TarantinoJson.read(reply.body(), JsonNode.class);
                return sha256 != null && sha256.equals(copy.path("sha256").asText())
                        ? ReplicationOutcome.COPIED : ReplicationOutcome.UNAVAILABLE;
            } catch (RuntimeException invalidAcknowledgement) {
                return ReplicationOutcome.UNAVAILABLE;
            }
        } catch (IOException e) {
            return ReplicationOutcome.NO_ANSWER;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ReplicationOutcome.NO_ANSWER;
        }
    }

    private HttpRequest request(WorkerAddress holder, int bookId, String targetNode) throws IOException {
        URI route = URI.create("http://%s:%d/internal/documents/%d/replicate".formatted(holder.host(), holder.port(), bookId));
        String body = TarantinoJson.mapper().writeValueAsString(Map.of(TARGET, targetNode));
        return HttpRequest.newBuilder(route)
                .timeout(timeout)
                .header(CONTENT_TYPE, JSON)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    private static ReplicationOutcome outcome(int status) {
        return switch (status) {
            case TARGET_WITHOUT_WORKER -> ReplicationOutcome.TARGET_WITHOUT_WORKER;
            case NOT_HELD -> ReplicationOutcome.NOT_HELD;
            default -> ReplicationOutcome.UNAVAILABLE;
        };
    }
}
