package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static java.net.HttpURLConnection.HTTP_OK;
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
import static org.ulpgc.tarantino.checks.ApiNames.ROLES_ACTIVE;
import static org.ulpgc.tarantino.checks.ApiNames.WORKER_ID;
import static org.ulpgc.tarantino.checks.ApiNames.WORKERS;

/**
 * Discovers registered workers through {@code GET /control/workers} and queries their {@code GET /ready/query}
 * endpoints to determine ready search instances and their logical {@code index_version} (SPEC §6.5 and §6.8).
 */
final class WorkerDiscovery {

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

    private final CheckedClient client;
    private final String operationalUrl;

    WorkerDiscovery(CheckedClient client, String operationalUrl) {
        this.client = client;
        this.operationalUrl = operationalUrl;
    }

    List<WorkerEndpoint> listWorkers() throws IOException, InterruptedException {
        CheckedClient.Response response = client.getRaw(operationalUrl + CONTROL_WORKERS);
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

    List<ReadyWorker> readyQueryWorkers() throws IOException, InterruptedException {
        List<ReadyWorker> ready = new ArrayList<>();
        for (WorkerEndpoint worker : listWorkers()) {
            if (!worker.alive()) {
                continue;
            }
            CheckedClient.Response readiness = client.getRaw(worker.baseUrl() + READY_QUERY);
            Stage3HeaderChecks.assertReadinessResponse(readiness, worker.workerId());
            if (readiness.status() == HTTP_OK) {
                JsonNode body = readiness.json();
                ready.add(new ReadyWorker(
                        worker,
                        body.get(DESIGN).asText(),
                        body.get(GENERATION).asInt(),
                        body.get(INDEX_VERSION).asText(),
                        body.get(BOOKS).asInt(),
                        body.get(LAG_SECONDS).asLong()
                ));
            }
        }
        ready.sort(Comparator.comparing(entry -> entry.worker().workerId()));
        return List.copyOf(ready);
    }

    Optional<String> publishedIndexVersion() throws IOException, InterruptedException {
        CheckedClient.Response response = client.getRaw(operationalUrl + INDEX_STATUS);
        if (response.status() != HTTP_OK || response.json() == null || !response.json().hasNonNull(INDEX_VERSION)) {
            return Optional.empty();
        }
        String version = response.json().get(INDEX_VERSION).asText();
        return Stage3HeaderChecks.isValidIndexVersion(version) ? Optional.of(version) : Optional.empty();
    }

    private static String requiredText(JsonNode node, String field) throws IOException {
        if (!node.hasNonNull(field) || node.get(field).asText().isBlank()) {
            throw new IOException("Worker entry missing required field: " + field);
        }
        return node.get(field).asText();
    }
}
