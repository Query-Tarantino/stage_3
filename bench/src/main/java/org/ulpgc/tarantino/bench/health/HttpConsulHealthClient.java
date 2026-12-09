package org.ulpgc.tarantino.bench.health;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * HTTP implementation of {@link ConsulHealthClient} using JDK {@link HttpClient} and Jackson.
 *
 * <p>Always queries {@code GET /v1/health/service/<service>} without {@code ?passing=true} so {@code warning},
 * {@code critical} and {@code maintenance} transitions are observed (SPEC §12.4). Requires an explicit Consul base URL
 * and performs no autodiscovery.
 *
 * <p>Deterministic fallbacks when optional Consul metadata fields are absent:
 * <ul>
 *   <li>{@code workerId}: {@code Service.Meta.worker_id}, else {@code Service.ID} without a trailing {@code -query}
 *       suffix, else empty string.</li>
 *   <li>{@code node}: {@code Service.Meta.node}, else {@code Node.Node}, else empty string.</li>
 *   <li>{@code address}: {@code Service.Address}, else {@code Node.Address}, else empty string.</li>
 *   <li>{@code design}: {@code Service.Meta.design}, else empty string.</li>
 * </ul>
 */
public final class HttpConsulHealthClient implements ConsulHealthClient {

    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(1);
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(1);

    private static final int HTTP_OK = 200;
    private static final String HEALTH_SERVICE_PATH = "/v1/health/service/";
    private static final String QUERY_ID_SUFFIX = "-query";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final Duration requestTimeout;
    private final HttpClient httpClient;
    private final boolean ownsClient;

    public HttpConsulHealthClient(String consulBaseUrl) {
        this(consulBaseUrl, DEFAULT_CONNECT_TIMEOUT, DEFAULT_REQUEST_TIMEOUT);
    }

    public HttpConsulHealthClient(String consulBaseUrl, Duration connectTimeout, Duration requestTimeout) {
        this(consulBaseUrl, requestTimeout, buildClient(connectTimeout), true);
    }

    public HttpConsulHealthClient(String consulBaseUrl, Duration requestTimeout, HttpClient httpClient) {
        this(consulBaseUrl, requestTimeout, requireClient(httpClient), false);
    }

    private HttpConsulHealthClient(
            String consulBaseUrl, Duration requestTimeout, HttpClient httpClient, boolean ownsClient) {
        this.baseUrl = normalizeBaseUrl(consulBaseUrl);
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("Request timeout must be positive");
        }
        this.requestTimeout = requestTimeout;
        this.httpClient = httpClient;
        this.ownsClient = ownsClient;
    }

    @Override
    public List<ServiceHealth> fetch(String serviceName) throws ConsulQueryException, InterruptedException {
        if (serviceName == null || serviceName.isBlank()) {
            throw new IllegalArgumentException("Service name must not be blank");
        }
        URI uri = endpointUri(serviceName.trim());
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException timeout) {
            throw new ConsulQueryException(
                    ConsulQueryException.Kind.TIMEOUT, null, "Timed out querying Consul at " + uri, timeout);
        } catch (IOException transport) {
            throw new ConsulQueryException(
                    ConsulQueryException.Kind.CONNECTION_ERROR, null, "Failed to reach Consul at " + uri, transport);
        }
        if (response.statusCode() != HTTP_OK) {
            throw new ConsulQueryException(
                    ConsulQueryException.Kind.HTTP_ERROR,
                    response.statusCode(),
                    "Consul returned HTTP " + response.statusCode() + " for " + uri);
        }
        return parseResponse(response.body());
    }

    @Override
    public void close() {
        if (ownsClient) {
            httpClient.close();
        }
    }

    URI endpointUri(String serviceName) {
        String encoded = URLEncoder.encode(serviceName, StandardCharsets.UTF_8).replace("+", "%20");
        return URI.create(baseUrl + HEALTH_SERVICE_PATH + encoded);
    }

    static List<ServiceHealth> parseResponse(String json) throws ConsulQueryException {
        if (json == null || json.isBlank()) {
            throw new ConsulQueryException(
                    ConsulQueryException.Kind.INVALID_RESPONSE, HTTP_OK, "Consul returned an empty response body");
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JsonProcessingException malformed) {
            throw new ConsulQueryException(
                    ConsulQueryException.Kind.INVALID_RESPONSE, HTTP_OK,
                    "Consul returned malformed JSON: " + malformed.getOriginalMessage(), malformed);
        }
        if (root == null || !root.isArray()) {
            throw new ConsulQueryException(
                    ConsulQueryException.Kind.INVALID_RESPONSE, HTTP_OK,
                    "Consul health response must be a JSON array");
        }
        List<ServiceHealth> instances = new ArrayList<>(root.size());
        for (JsonNode entry : root) {
            instances.add(parseEntry(entry));
        }
        instances.sort(ServiceHealth.ORDER);
        return List.copyOf(instances);
    }

    private static ServiceHealth parseEntry(JsonNode entry) throws ConsulQueryException {
        if (entry == null || !entry.isObject()) {
            throw new ConsulQueryException(
                    ConsulQueryException.Kind.INVALID_RESPONSE, HTTP_OK,
                    "Consul health entry must be a JSON object");
        }
        JsonNode serviceNode = entry.get("Service");
        if (serviceNode == null || !serviceNode.isObject()) {
            throw new ConsulQueryException(
                    ConsulQueryException.Kind.INVALID_RESPONSE, HTTP_OK,
                    "Consul health entry is missing Service object");
        }
        JsonNode nodeObject = entry.get("Node");
        JsonNode metaObject = serviceNode.get("Meta");

        String serviceId = textField(serviceNode, "ID");
        String workerId = firstNonBlank(textField(metaObject, "worker_id"), deriveWorkerId(serviceId));
        String node = firstNonBlank(textField(metaObject, "node"), textField(nodeObject, "Node"));
        String design = textField(metaObject, "design");
        String address = firstNonBlank(textField(serviceNode, "Address"), textField(nodeObject, "Address"));
        int port = parsePort(serviceNode.get("Port"));

        List<ConsulCheck> checks = parseChecks(entry.get("Checks"));
        List<ConsulCheck> serviceChecks = checks.stream()
                .filter(check -> check.isServiceCheck(serviceId))
                .toList();
        List<ConsulCheck> nodeChecks = checks.stream()
                .filter(ConsulCheck::isNodeCheck)
                .toList();

        return new ServiceHealth(
                workerId,
                node,
                design,
                address,
                port,
                serviceId,
                HealthStatus.aggregate(checks),
                HealthStatus.aggregate(serviceChecks),
                HealthStatus.aggregate(nodeChecks),
                checks);
    }

    private static List<ConsulCheck> parseChecks(JsonNode checksNode) throws ConsulQueryException {
        if (checksNode == null || checksNode.isNull()) {
            return List.of();
        }
        if (!checksNode.isArray()) {
            throw new ConsulQueryException(
                    ConsulQueryException.Kind.INVALID_RESPONSE, HTTP_OK,
                    "Consul health entry Checks field must be a JSON array");
        }
        List<ConsulCheck> checks = new ArrayList<>(checksNode.size());
        for (JsonNode checkNode : checksNode) {
            if (checkNode == null || !checkNode.isObject()) {
                throw new ConsulQueryException(
                        ConsulQueryException.Kind.INVALID_RESPONSE, HTTP_OK,
                        "Consul check element must be a JSON object");
            }
            String checkId = textField(checkNode, "CheckID");
            String serviceId = textField(checkNode, "ServiceID");
            String rawStatus = textField(checkNode, "Status");
            String output = textField(checkNode, "Output");
            checks.add(new ConsulCheck(checkId, serviceId, rawStatus, HealthStatus.parse(rawStatus), output));
        }
        return List.copyOf(checks);
    }

    private static int parsePort(JsonNode portNode) throws ConsulQueryException {
        if (portNode == null || portNode.isNull()) {
            return 0;
        }
        if (!portNode.isIntegralNumber() || !portNode.canConvertToInt()) {
            throw new ConsulQueryException(
                    ConsulQueryException.Kind.INVALID_RESPONSE, HTTP_OK,
                    "Consul Service.Port must be an integer");
        }
        int port = portNode.asInt();
        if (port < 0 || port > 65535) {
            throw new ConsulQueryException(
                    ConsulQueryException.Kind.INVALID_RESPONSE, HTTP_OK,
                    "Consul Service.Port out of range: " + port);
        }
        return port;
    }

    private static String deriveWorkerId(String serviceId) {
        if (serviceId.endsWith(QUERY_ID_SUFFIX) && serviceId.length() > QUERY_ID_SUFFIX.length()) {
            return serviceId.substring(0, serviceId.length() - QUERY_ID_SUFFIX.length());
        }
        return serviceId;
    }

    private static String textField(JsonNode parent, String field) {
        if (parent == null || !parent.isObject()) {
            return "";
        }
        JsonNode value = parent.get(field);
        return value != null && value.isTextual() ? value.asText().trim() : "";
    }

    private static String firstNonBlank(String primary, String fallback) {
        return primary != null && !primary.isEmpty() ? primary : (fallback == null ? "" : fallback);
    }

    private static HttpClient buildClient(Duration connectTimeout) {
        if (connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()) {
            throw new IllegalArgumentException("Connect timeout must be positive");
        }
        return HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    private static HttpClient requireClient(HttpClient httpClient) {
        if (httpClient == null) {
            throw new IllegalArgumentException("HttpClient is required");
        }
        return httpClient;
    }

    private static String normalizeBaseUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Consul base URL must not be blank");
        }
        String trimmed = raw.trim();
        URI uri = URI.create(trimmed);
        String scheme = uri.getScheme();
        if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException("Consul base URL must be http(s) with a host: " + raw);
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
