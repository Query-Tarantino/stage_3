package org.ulpgc.tarantino.devops.monitor.adapters.library;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterWorker;
import org.ulpgc.tarantino.devops.monitor.model.library.CopyAnswer;
import org.ulpgc.tarantino.devops.monitor.ports.DocumentPeers;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The group's alive workers from {@code GET /control/workers}, and their {@code GET /internal/documents/{book_id}},
 * each given {@code TARANTINO_PEER_TIMEOUT_SECONDS} (SPEC §4.6 and §6.8).
 */
public final class HttpDocumentPeers implements DocumentPeers {

    private static final int OK = 200;
    private static final int NOT_FOUND = 404;

    private final Supplier<List<ClusterWorker>> workers;
    private final Duration peerTimeout;
    private final HttpClient client;

    public HttpDocumentPeers(Supplier<List<ClusterWorker>> workers, Duration peerTimeout) {
        this.workers = workers;
        this.peerTimeout = peerTimeout;
        this.client = HttpClient.newBuilder().connectTimeout(peerTimeout).build();
    }

    @Override
    public Map<String, List<String>> aliveWorkers() {
        return workers.get().stream().filter(ClusterWorker::alive).sorted(Comparator.comparing(ClusterWorker::workerId))
                .collect(Collectors.groupingBy(ClusterWorker::node,
                        Collectors.mapping(worker -> worker.host() + ":" + worker.port(), Collectors.toList())));
    }

    @Override
    public CopyAnswer copy(String worker, int bookId) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://" + worker + "/internal/documents/" + bookId)).timeout(peerTimeout).GET().build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == NOT_FOUND) {
                return new CopyAnswer.Missing();
            }
            if (response.statusCode() != OK) {
                return new CopyAnswer.Silent("answered " + response.statusCode());
            }
            JsonNode copy;
            try {
                copy = TarantinoJson.read(response.body(), JsonNode.class);
                if (copy == null || !copy.path("header").isTextual() || !copy.path("body").isTextual()) {
                    return new CopyAnswer.Silent("invalid document response");
                }
            } catch (RuntimeException invalid) {
                return new CopyAnswer.Silent("invalid document response");
            }
            return new CopyAnswer.Found(copy.path("header").asText(), copy.path("body").asText());
        } catch (IOException unanswered) {
            return new CopyAnswer.Silent("no answer within " + peerTimeout.toSeconds() + " s");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new CopyAnswer.Silent("interrupted");
        }
    }
}
