package org.ulpgc.tarantino.bench.recovery;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Asks a gateway: its public port for books and searches, its operations port for {@code control} (SPEC §6.1), at
 * {@code TARANTINO_PUBLIC_URL} and {@code TARANTINO_OPERATIONAL_URL} (SPEC §4.7).
 */
public class HttpStack implements Stack {

    static final String PUBLIC_URL = "TARANTINO_PUBLIC_URL";
    public static final String OPERATIONAL_URL = "TARANTINO_OPERATIONAL_URL";
    static final String DEFAULT_PUBLIC_URL = "http://localhost:8080";
    public static final String DEFAULT_OPERATIONAL_URL = "http://localhost:8081";

    private static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(5);

    private final String frontEnd;
    private final String operations;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(CLIENT_TIMEOUT).build();

    public HttpStack(String frontEnd, String operations) {
        this.frontEnd = frontEnd;
        this.operations = operations;
    }

    public static HttpStack of(Map<String, String> environment) {
        return new HttpStack(publicUrl(environment), operationalUrl(environment));
    }

    /** The public port of the gateway {@code bench} searches through, from {@code TARANTINO_PUBLIC_URL} (SPEC §4.7). */
    public static String publicUrl(Map<String, String> environment) {
        return environment.getOrDefault(PUBLIC_URL, DEFAULT_PUBLIC_URL);
    }

    /** The operations port of the gateway {@code bench} asks, from {@code TARANTINO_OPERATIONAL_URL} (SPEC §4.7). */
    public static String operationalUrl(Map<String, String> environment) {
        return environment.getOrDefault(OPERATIONAL_URL, DEFAULT_OPERATIONAL_URL);
    }

    @Override
    public Answer controlStatus() {
        return get(operations + "/control/status");
    }

    @Override
    public Answer book(int bookId) {
        return get(frontEnd + "/books/" + bookId);
    }

    @Override
    public Answer search(String query, int offset, int limit) {
        return get(frontEnd + "/search?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8).replace("+", "%20")
                + "&offset=" + offset + "&limit=" + limit);
    }

    private Answer get(String url) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(CLIENT_TIMEOUT).GET().build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return new Answer(response.statusCode(), body(response.body()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static JsonNode body(String json) {
        try {
            return TarantinoJson.mapper().readTree(json);
        } catch (IOException e) {
            return TarantinoJson.mapper().missingNode();
        }
    }
}
