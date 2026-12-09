package org.ulpgc.tarantino.bench.faultload;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * JDK {@link HttpClient}-backed implementation of {@link FaultLoadClient} (SPEC §6.3 and §8.4).
 *
 * <p>Executes one GET request per call against an explicit gateway base URL with redirects disabled and zero
 * client-side retries, capturing {@code X-Request-Id}, {@code X-Tarantino-Worker}, {@code X-Tarantino-Node} and
 * {@code X-Tarantino-Index-Version}. Response bodies are discarded for normal queries and read as UTF-8 strings only
 * when requested for probe validation.</p>
 */
public final class HttpFaultLoadClient implements FaultLoadClient {

    public static final String HEADER_REQUEST_ID = "X-Request-Id";
    public static final String HEADER_WORKER = "X-Tarantino-Worker";
    public static final String HEADER_NODE = "X-Tarantino-Node";
    public static final String HEADER_INDEX_VERSION = "X-Tarantino-Index-Version";

    private static final int HTTP_OK = 200;

    private final String baseUrl;
    private final HttpClient httpClient;
    private final boolean ownsClient;

    /** Creates an HTTP client targeting {@code gatewayBaseUrl} with {@code connectTimeout} and no retries. */
    public HttpFaultLoadClient(String gatewayBaseUrl, Duration connectTimeout) {
        this(gatewayBaseUrl, buildClient(connectTimeout), true);
    }

    /** Creates a client with an injected {@link HttpClient} for testing or resource sharing. */
    public HttpFaultLoadClient(String gatewayBaseUrl, HttpClient httpClient) {
        this(gatewayBaseUrl, httpClient, false);
    }

    private HttpFaultLoadClient(String gatewayBaseUrl, HttpClient httpClient, boolean ownsClient) {
        this.baseUrl = validateBaseUrl(gatewayBaseUrl);
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        this.ownsClient = ownsClient;
    }

    @Override
    public Response execute(String path, Duration timeout) throws InterruptedException {
        return execute(path, timeout, false);
    }

    @Override
    public Response execute(String path, Duration timeout, boolean captureBody) throws InterruptedException {
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(timeout, "timeout must not be null");
        if (path.isBlank() || !path.startsWith("/")) {
            throw new IllegalArgumentException("path must start with '/': " + path);
        }
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive: " + timeout);
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .GET()
                .build();
        try {
            if (captureBody) {
                HttpResponse<String> response = httpClient.send(
                        request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                Optional<String> body = response.statusCode() == HTTP_OK
                        ? Optional.ofNullable(response.body())
                        : Optional.empty();
                return toReply(response.statusCode(), response.headers(), body);
            }
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            return toReply(response.statusCode(), response.headers(), Optional.empty());
        } catch (HttpTimeoutException e) {
            return new TimedOut(messageOrClass(e));
        } catch (IOException e) {
            return new ConnectionFailed(messageOrClass(e));
        }
    }

    @Override
    public void close() {
        if (ownsClient) {
            httpClient.close();
        }
    }

    private static HttpReply toReply(int statusCode, HttpHeaders headers, Optional<String> body) {
        return new HttpReply(
                statusCode,
                header(headers, HEADER_REQUEST_ID),
                header(headers, HEADER_WORKER),
                header(headers, HEADER_NODE),
                header(headers, HEADER_INDEX_VERSION),
                body);
    }

    private static HttpClient buildClient(Duration connectTimeout) {
        Objects.requireNonNull(connectTimeout, "connectTimeout must not be null");
        if (connectTimeout.isZero() || connectTimeout.isNegative()) {
            throw new IllegalArgumentException("connectTimeout must be positive: " + connectTimeout);
        }
        return HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    private static Optional<String> header(HttpHeaders headers, String name) {
        return headers.firstValue(name).map(String::strip).filter(value -> !value.isEmpty());
    }

    private static String validateBaseUrl(String rawUrl) {
        Objects.requireNonNull(rawUrl, "gatewayBaseUrl must not be null");
        String trimmed = rawUrl.strip();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("gatewayBaseUrl must not be blank");
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid gatewayBaseUrl: " + rawUrl, e);
        }
        String scheme = uri.getScheme();
        if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException("gatewayBaseUrl must be an absolute http/https URL with host: " + rawUrl);
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String messageOrClass(Exception e) {
        return e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
    }
}
