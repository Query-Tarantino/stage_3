package org.ulpgc.tarantino.bench.held;

import org.ulpgc.tarantino.bench.held.HeldWork.HeldWorker;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collection;
import java.util.List;

/** {@code GET /control/workers} (SPEC §6.5) through the operations port of a gateway, or straight to {@code control}. */
final class ControlWorkers {

    private static final String WORKERS = "/control/workers";
    private static final int OK = 200;

    private final URI operations;
    private final Duration timeout;

    ControlWorkers(URI operations, Duration timeout) {
        this.operations = operations;
        this.timeout = timeout;
    }

    /** The workers of these nodes, alive or not, in the order {@code control} lists them. */
    List<HeldWorker> of(Collection<String> nodes) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(timeout).build()) {
            HttpRequest request = HttpRequest.newBuilder(operations.resolve(WORKERS)).timeout(timeout).build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != OK) {
                throw new IOException(WORKERS + " answered " + response.statusCode());
            }
            return TarantinoJson.read(response.body(), Listed.class).workers().stream()
                    .filter(worker -> nodes.contains(worker.node()))
                    .toList();
        }
    }

    private record Listed(List<HeldWorker> workers) {
    }
}
