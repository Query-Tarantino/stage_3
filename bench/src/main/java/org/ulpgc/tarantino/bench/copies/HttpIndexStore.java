package org.ulpgc.tarantino.bench.copies;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.OptionalDouble;

/** {@link IndexStore} from {@code GET /index/status} through a gateway's operations port (SPEC §6.5). */
final class HttpIndexStore implements IndexStore {

    private static final String INDEX_STATUS = "/index/status";
    private static final String DESIGN = "design";
    private static final String LOCAL = "local";
    private static final String INDEX_SIZE_MB = "index_size_mb";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final String operationalUrl;

    HttpIndexStore(String operationalUrl) {
        this.operationalUrl = operationalUrl;
    }

    @Override
    public OptionalDouble mebibytes() {
        JsonNode status = status();
        return LOCAL.equals(status.path(DESIGN).asText()) ? OptionalDouble.of(status.path(INDEX_SIZE_MB).asDouble())
                : OptionalDouble.empty();
    }

    private JsonNode status() {
        HttpRequest request = HttpRequest.newBuilder(URI.create(operationalUrl + INDEX_STATUS)).timeout(TIMEOUT).GET().build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return TarantinoJson.mapper().readTree(client.send(request, HttpResponse.BodyHandlers.ofString()).body());
        } catch (IOException unanswered) {
            throw new UncheckedIOException(unanswered);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
