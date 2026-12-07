package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.LongSupplier;

import static java.net.HttpURLConnection.HTTP_OK;
import static java.net.HttpURLConnection.HTTP_UNAVAILABLE;
import static org.ulpgc.tarantino.checks.ApiNames.ALIVE;
import static org.ulpgc.tarantino.checks.ApiNames.BOOKS;
import static org.ulpgc.tarantino.checks.ApiNames.CONTROL_WORKERS;
import static org.ulpgc.tarantino.checks.ApiNames.DESIGN;
import static org.ulpgc.tarantino.checks.ApiNames.GENERATION;
import static org.ulpgc.tarantino.checks.ApiNames.HOST;
import static org.ulpgc.tarantino.checks.ApiNames.INDEX_STATUS;
import static org.ulpgc.tarantino.checks.ApiNames.INDEX_VERSION;
import static org.ulpgc.tarantino.checks.ApiNames.LAG_SECONDS;
import static org.ulpgc.tarantino.checks.ApiNames.NODE;
import static org.ulpgc.tarantino.checks.ApiNames.PORT;
import static org.ulpgc.tarantino.checks.ApiNames.READY_QUERY;
import static org.ulpgc.tarantino.checks.ApiNames.REASONS;
import static org.ulpgc.tarantino.checks.ApiNames.RETRY_AFTER;
import static org.ulpgc.tarantino.checks.ApiNames.ROLES_ACTIVE;
import static org.ulpgc.tarantino.checks.ApiNames.WORKER_ID;
import static org.ulpgc.tarantino.checks.ApiNames.WORKERS;

/**
 * Discovers registered workers through {@code GET /control/workers}, queries their {@code GET /ready/query} endpoints
 * and reads {@code GET /index/status} (SPEC §6.5, §6.8 and §9). Operational reads on port 8081 retry transient
 * {@code 503} responses and transport errors honouring {@code Retry-After} within a bounded time budget.
 */
final class WorkerDiscovery {

    static final Duration DEFAULT_RETRY_DELAY = Duration.ofMillis(200);

    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration delay) throws InterruptedException;
    }

    record WorkerEndpoint(
            String workerId,
            String node,
            String host,
            int port,
            boolean alive,
            List<String> rolesActive) {

        String baseUrl() {
            return "http://" + host + ":" + port;
        }
    }

    record ReadyWorker(
            WorkerEndpoint worker,
            String design,
            int generation,
            String indexVersion,
            int books,
            long lagSeconds) {
    }

    record NotReadyWorker(
            String workerId,
            String node,
            String host,
            int port,
            List<String> reasons) {
    }

    record DiscoveryResult(
            List<ReadyWorker> ready,
            List<NotReadyWorker> notReady) {
    }

    private final CheckedClient client;
    private final String operationalUrl;
    private final Duration retryBudget;
    private final Duration defaultRetryDelay;
    private final LongSupplier nanoTime;
    private final Sleeper sleeper;

    WorkerDiscovery(CheckedClient client, String operationalUrl) {
        this(client, operationalUrl, client.requestTimeout(), DEFAULT_RETRY_DELAY,
                System::nanoTime, delay -> Thread.sleep(delay.toMillis()));
    }

    WorkerDiscovery(
            CheckedClient client,
            String operationalUrl,
            Duration retryBudget,
            Duration defaultRetryDelay,
            LongSupplier nanoTime,
            Sleeper sleeper) {
        this.client = client;
        this.operationalUrl = operationalUrl;
        this.retryBudget = retryBudget;
        this.defaultRetryDelay = defaultRetryDelay;
        this.nanoTime = nanoTime;
        this.sleeper = sleeper;
    }

    List<WorkerEndpoint> listWorkers() throws IOException, InterruptedException {
        CheckedClient.Response response = getOperationalWithRetry(CONTROL_WORKERS);
        if (response.status() != HTTP_OK) {
            throw new IOException("GET " + CONTROL_WORKERS + " returned HTTP " + response.status());
        }
        JsonNode json = response.json();
        if (json == null || !json.has(WORKERS) || !json.get(WORKERS).isArray()) {
            throw new IOException("GET " + CONTROL_WORKERS + " did not return a workers array");
        }
        List<WorkerEndpoint> endpoints = new ArrayList<>();
        for (JsonNode entry : json.get(WORKERS)) {
            List<String> activeRoles = new ArrayList<>();
            if (entry.has(ROLES_ACTIVE) && entry.get(ROLES_ACTIVE).isArray()) {
                for (JsonNode role : entry.get(ROLES_ACTIVE)) {
                    activeRoles.add(role.asText());
                }
            }
            endpoints.add(new WorkerEndpoint(
                    requiredText(entry, WORKER_ID),
                    requiredText(entry, NODE),
                    requiredText(entry, HOST),
                    entry.path(PORT).asInt(ApiNames.WORKER_DEFAULT_PORT),
                    entry.path(ALIVE).asBoolean(false),
                    List.copyOf(activeRoles)
            ));
        }
        endpoints.sort(Comparator.comparing(WorkerEndpoint::workerId));
        return List.copyOf(endpoints);
    }

    DiscoveryResult discoverQueryWorkers() throws IOException, InterruptedException {
        List<ReadyWorker> ready = new ArrayList<>();
        List<NotReadyWorker> notReady = new ArrayList<>();
        for (WorkerEndpoint worker : listWorkers()) {
            if (!worker.alive()) {
                continue;
            }
            CheckedClient.Response readiness = client.getRaw(worker.baseUrl() + READY_QUERY);
            Stage3HeaderChecks.assertReadinessResponse(readiness, worker.workerId());
            JsonNode body = readiness.json();
            if (readiness.status() == HTTP_OK) {
                ready.add(new ReadyWorker(
                        worker,
                        body.get(DESIGN).asText(),
                        body.get(GENERATION).asInt(),
                        body.get(INDEX_VERSION).asText(),
                        body.get(BOOKS).asInt(),
                        body.get(LAG_SECONDS).asLong()
                ));
            } else {
                List<String> reasons = new ArrayList<>();
                for (JsonNode reason : body.get(REASONS)) {
                    reasons.add(reason.asText());
                }
                notReady.add(new NotReadyWorker(
                        worker.workerId(),
                        worker.node(),
                        worker.host(),
                        worker.port(),
                        List.copyOf(reasons)
                ));
            }
        }
        ready.sort(Comparator.comparing(entry -> entry.worker().workerId()));
        notReady.sort(Comparator.comparing(NotReadyWorker::workerId));
        return new DiscoveryResult(List.copyOf(ready), List.copyOf(notReady));
    }

    List<ReadyWorker> readyQueryWorkers() throws IOException, InterruptedException {
        return discoverQueryWorkers().ready();
    }

    /**
     * Reads and validates the published {@code index_version} from {@code GET /index/status} (SPEC §6.4 and §9).
     *
     * @throws IOException if the request fails, returns a non-200 status, or omits/malforms {@code index_version}
     */
    String requirePublishedIndexVersion() throws IOException, InterruptedException {
        CheckedClient.Response response = getOperationalWithRetry(INDEX_STATUS);
        if (response.status() != HTTP_OK) {
            throw new IOException("GET " + INDEX_STATUS + " returned HTTP " + response.status());
        }
        JsonNode body = response.json();
        if (body == null || !body.isObject() || !body.hasNonNull(INDEX_VERSION)) {
            throw new IOException("GET " + INDEX_STATUS + " response is missing " + INDEX_VERSION);
        }
        JsonNode versionNode = body.get(INDEX_VERSION);
        if (!versionNode.isTextual() || versionNode.asText().isBlank()) {
            throw new IOException("GET " + INDEX_STATUS + " returned non-text or blank " + INDEX_VERSION);
        }
        String version = versionNode.asText();
        if (!Stage3HeaderChecks.isValidIndexVersion(version)) {
            throw new IOException("GET " + INDEX_STATUS + " returned malformed " + INDEX_VERSION + ": " + version);
        }
        return version;
    }

    private CheckedClient.Response getOperationalWithRetry(String path) throws IOException, InterruptedException {
        long deadlineNanos = nanoTime.getAsLong() + retryBudget.toNanos();
        String url = operationalUrl + path;
        while (true) {
            try {
                CheckedClient.Response response = client.getRaw(url);
                if (response.status() != HTTP_UNAVAILABLE) {
                    return response;
                }
                Duration delay = parseRetryAfter(response.header(RETRY_AFTER), defaultRetryDelay);
                long remainingNanos = deadlineNanos - nanoTime.getAsLong();
                if (remainingNanos <= 0L || delay.toNanos() > remainingNanos) {
                    return response;
                }
                sleeper.sleep(delay);
            } catch (JsonProcessingException invalidJson) {
                throw new IOException("GET " + path + " returned invalid JSON: " + invalidJson.getOriginalMessage(), invalidJson);
            } catch (IOException transportError) {
                long remainingNanos = deadlineNanos - nanoTime.getAsLong();
                if (remainingNanos <= 0L) {
                    throw transportError;
                }
                Duration delay = defaultRetryDelay.toNanos() < remainingNanos
                        ? defaultRetryDelay
                        : Duration.ofNanos(remainingNanos);
                sleeper.sleep(delay);
            }
        }
    }

    static Duration parseRetryAfter(String headerValue, Duration fallback) {
        if (headerValue == null || headerValue.isBlank()) {
            return fallback;
        }
        try {
            long seconds = Long.parseLong(headerValue.trim());
            return seconds > 0L ? Duration.ofSeconds(seconds) : fallback;
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    private static String requiredText(JsonNode node, String field) throws IOException {
        if (!node.hasNonNull(field) || node.get(field).asText().isBlank()) {
            throw new IOException("Worker entry missing required field: " + field);
        }
        return node.get(field).asText();
    }
}
