package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * An HTTP client that validates responses against {@code api/openapi.yaml} with separate connect and
 * per-request timeouts (SPEC §4.7 and §6.7).
 */
public class CheckedClient {

    private static final ObjectMapper MAPPER = TarantinoJson.mapper();

    private final HttpClient client;
    private final OpenApiValidator validator;
    private final Duration connectTimeout;
    private final Duration requestTimeout;

    public CheckedClient(OpenApiValidator validator) {
        this(validator, ChecksConfig.DEFAULT_CONNECT_TIMEOUT, Duration.ofSeconds(ChecksConfig.DEFAULT_REQUEST_TIMEOUT_SECONDS));
    }

    public CheckedClient(OpenApiValidator validator, Duration requestTimeout) {
        this(validator, ChecksConfig.DEFAULT_CONNECT_TIMEOUT, requestTimeout);
    }

    public CheckedClient(OpenApiValidator validator, Duration connectTimeout, Duration requestTimeout) {
        this.connectTimeout = requirePositive(connectTimeout, "connectTimeout");
        this.requestTimeout = requirePositive(requestTimeout, ChecksConfig.REQUEST_TIMEOUT_SECONDS);
        this.client = HttpClient.newBuilder().connectTimeout(this.connectTimeout).build();
        this.validator = validator;
    }

    public OpenApiValidator validator() {
        return validator;
    }

    public Duration connectTimeout() {
        return connectTimeout;
    }

    public Duration requestTimeout() {
        return requestTimeout;
    }

    public Response get(String url) throws IOException, InterruptedException {
        return get(url, Map.of());
    }

    public Response get(String url, Map<String, String> headers) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        HttpRequest request = requestBuilder(uri, headers).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        return validateAndWrap("GET", pathAndQuery(uri), response);
    }

    public Response getRaw(String url) throws IOException, InterruptedException {
        return getRaw(url, Map.of());
    }

    public Response getRaw(String url, Map<String, String> headers) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        HttpRequest request = requestBuilder(uri, headers).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        return wrapRaw(response);
    }

    public Response post(String url, String body) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        HttpRequest.Builder builder = requestBuilder(uri, Map.of()).POST(bodyPublisher(body));
        if (body != null && !body.isBlank()) {
            builder.header("Content-Type", "application/json");
        }
        HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return validateAndWrap("POST", pathAndQuery(uri), response);
    }

    public Response postRaw(String url, String body) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        HttpRequest.Builder builder = requestBuilder(uri, Map.of()).POST(bodyPublisher(body));
        if (body != null && !body.isBlank()) {
            builder.header("Content-Type", "application/json");
        }
        HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return wrapRaw(response);
    }

    public Response put(String url, String body) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        HttpRequest.Builder builder = requestBuilder(uri, Map.of()).PUT(bodyPublisher(body));
        if (body != null && !body.isBlank()) {
            builder.header("Content-Type", "application/json");
        }
        HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return validateAndWrap("PUT", pathAndQuery(uri), response);
    }

    public Response putRaw(String url, String body) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        HttpRequest.Builder builder = requestBuilder(uri, Map.of()).PUT(bodyPublisher(body));
        if (body != null && !body.isBlank()) {
            builder.header("Content-Type", "application/json");
        }
        HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return wrapRaw(response);
    }

    public Response validateAndWrap(String method, String path, int status, Map<String, List<String>> headers, String body) throws IOException {
        validator.validateResponse(method, path, status, headers, body);
        return wrap(status, headers, body);
    }

    public Response wrapRaw(int status, Map<String, List<String>> headers, String body) throws IOException {
        return wrap(status, headers, body);
    }

    private HttpRequest.Builder requestBuilder(URI uri, Map<String, String> headers) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(requestTimeout);
        headers.forEach(builder::header);
        return builder;
    }

    private static HttpRequest.BodyPublisher bodyPublisher(String body) {
        return body == null || body.isBlank()
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
    }

    private Response validateAndWrap(String method, String path, HttpResponse<String> response) throws IOException {
        return validateAndWrap(method, path, response.statusCode(), response.headers().map(), response.body());
    }

    private Response wrapRaw(HttpResponse<String> response) throws IOException {
        return wrap(response.statusCode(), response.headers().map(), response.body());
    }

    private static Response wrap(int status, Map<String, List<String>> headers, String body) throws IOException {
        JsonNode json = (body != null && !body.isBlank() && isJson(headers)) ? MAPPER.readTree(body) : null;
        return new Response(status, headers, body, json);
    }

    private static boolean isJson(Map<String, List<String>> headers) {
        return headers.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase("Content-Type"))
                .flatMap(entry -> entry.getValue().stream())
                .anyMatch(mediaType -> mediaType.contains("json"));
    }

    private static String pathAndQuery(URI uri) {
        String path = uri.getRawPath();
        String query = uri.getRawQuery();
        return query == null ? path : path + "?" + query;
    }

    private static Duration requirePositive(Duration duration, String name) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return duration;
    }

    public record Response(int status, Map<String, List<String>> headers, String body, JsonNode json) {
        public String header(String name) {
            return headers.entrySet().stream()
                    .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                    .flatMap(entry -> entry.getValue().stream())
                    .findFirst()
                    .orElse(null);
        }
    }
}
