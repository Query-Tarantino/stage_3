package org.ulpgc.tarantino.bench.manifest;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.StreamSupport;

/** Asks {@code control} through the gateway's operations port, and each process its own clock on its own port. */
public record HttpClusterApi(String operationalUrl, HttpClient client) implements ClusterApi {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final int OK = 200;

    public static HttpClusterApi of(String operationalUrl) {
        return new HttpClusterApi(operationalUrl, HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
    }

    @Override
    public List<JsonNode> workers() {
        return StreamSupport.stream(get(operationalUrl + "/control/workers").path("workers").spliterator(), false).toList();
    }

    @Override
    public Instant now(String host, int port) {
        return Instant.parse(get("http://" + host + ":" + port + "/internal/time").path("now").asText());
    }

    private JsonNode get(String url) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != OK) {
                throw new IllegalStateException(url + " answered " + response.statusCode());
            }
            return TarantinoJson.mapper().readTree(response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
