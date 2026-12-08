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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Asks the alive workers of a node, in turn, for the digest of its copy of a book (SPEC §6.8), each within
 * {@code TARANTINO_PEER_TIMEOUT_SECONDS}: the first {@code 200} or {@code 404} decides, and a node none of whose workers
 * gives either is unreachable.
 */
public final class HttpNodeDigests implements NodeDigests {

    private static final int FOUND = 200;
    private static final int NOT_FOUND = 404;
    private static final String SHA256 = "sha256";

    private final Map<String, List<WorkerAddress>> aliveByNode;
    private final HttpClient client;
    private final Duration timeout;

    public HttpNodeDigests(List<WorkerAddress> aliveWorkers, HttpClient client, Duration timeout) {
        this.aliveByNode = aliveWorkers.stream().collect(Collectors.groupingBy(WorkerAddress::node));
        this.client = client;
        this.timeout = timeout;
    }

    @Override
    public CopyState copy(String node, int bookId, String expectedSha256) {
        return aliveByNode.getOrDefault(node, List.of()).stream()
                .map(worker -> answer(worker, bookId, expectedSha256))
                .flatMap(Optional::stream)
                .findFirst()
                .orElse(CopyState.UNREACHABLE);
    }

    private Optional<CopyState> answer(WorkerAddress worker, int bookId, String expectedSha256) {
        try {
            HttpResponse<String> response = client.send(request(worker, bookId), HttpResponse.BodyHandlers.ofString());
            return switch (response.statusCode()) {
                case FOUND -> Optional.of(digestOf(response).equals(expectedSha256) ? CopyState.OK : CopyState.CORRUPT);
                case NOT_FOUND -> Optional.of(CopyState.ABSENT);
                default -> Optional.empty();
            };
        } catch (IOException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private HttpRequest request(WorkerAddress worker, int bookId) {
        URI digest = URI.create("http://%s:%d/internal/documents/%d/digest".formatted(worker.host(), worker.port(), bookId));
        return HttpRequest.newBuilder(digest).timeout(timeout).build();
    }

    private static String digestOf(HttpResponse<String> response) throws IOException {
        JsonNode body = TarantinoJson.mapper().readTree(response.body());
        return body.path(SHA256).asText();
    }
}
