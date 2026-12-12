package org.ulpgc.tarantino.checks;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static java.net.HttpURLConnection.HTTP_OK;
import static org.ulpgc.tarantino.checks.ApiNames.CONTROL_DEFAULT_PORT;
import static org.ulpgc.tarantino.checks.ApiNames.HEALTH;
import static org.ulpgc.tarantino.checks.ApiNames.READY_QUERY;
import static org.ulpgc.tarantino.checks.ApiNames.WORKER_DEFAULT_PORT;

/**
 * Validates Stage 3 liveness ({@code GET /health}) and query readiness ({@code GET /ready/query}) across cluster
 * workers and {@code control} instances (SPEC §6.5, §6.8 and §12.2). Distinguishes liveness failures from readiness
 * {@code 503} states and falls back to remote SSH execution via {@link InsideCompose} when direct ports are not
 * reachable, without assuming local Docker on the operator host.
 */
final class HealthChecks {

    private static final Logger LOGGER = LoggerFactory.getLogger(HealthChecks.class);
    private static final String WORKER_SERVICE = "worker";
    private static final String CONTROL_SERVICE = "control";
    private static final int MAX_CONTROL_NODES = 3;

    record ProbeSummary(String target, int livenessStatus, Integer readinessStatus, boolean ready) {
    }

    private final CheckedClient client;
    private final WorkerDiscovery discovery;
    private final Optional<NodeInventory> inventory;
    private final Optional<InsideCompose> insideCompose;

    HealthChecks(CheckedClient client, String operationalUrl) {
        this(client, operationalUrl, NodeInventory.findDefault(), Optional.empty());
    }

    HealthChecks(
            CheckedClient client,
            String operationalUrl,
            Optional<NodeInventory> inventory,
            Optional<InsideCompose> insideCompose) {
        this.client = client;
        this.discovery = new WorkerDiscovery(client, operationalUrl);
        this.inventory = inventory == null ? Optional.empty() : inventory;
        this.insideCompose = insideCompose == null ? Optional.empty() : insideCompose;
    }

    List<ProbeSummary> check() throws IOException, InterruptedException {
        LOGGER.info("Checking Stage 3 /health (liveness) and /ready/query (readiness)");
        List<ProbeSummary> summaries = new ArrayList<>();
        List<WorkerDiscovery.WorkerEndpoint> workers = discoverWorkersOrEmpty();
        if (!workers.isEmpty()) {
            for (WorkerDiscovery.WorkerEndpoint worker : workers) {
                if (!worker.alive()) {
                    continue;
                }
                summaries.add(checkWorker(worker));
            }
        } else if (inventory.isPresent()) {
            for (NodeInventory.Node node : inventory.get().nodes()) {
                summaries.add(checkWorkerOnNode(node));
            }
        } else {
            summaries.add(checkDirectLocalhostWorker());
        }

        summaries.addAll(checkControlInstances());
        return List.copyOf(summaries);
    }

    private ProbeSummary checkWorker(WorkerDiscovery.WorkerEndpoint worker) throws IOException, InterruptedException {
        CheckedClient.Response health = probeWithSshFallback(
                worker.baseUrl() + HEALTH,
                worker.node(),
                WORKER_SERVICE,
                "http://localhost:" + worker.port() + HEALTH);
        Stage3HeaderChecks.assertHealthResponse(health, worker.workerId());

        CheckedClient.Response readiness = probeWithSshFallback(
                worker.baseUrl() + READY_QUERY,
                worker.node(),
                WORKER_SERVICE,
                "http://localhost:" + worker.port() + READY_QUERY);
        Stage3HeaderChecks.assertReadinessResponse(readiness, worker.workerId());
        boolean ready = readiness.status() == HTTP_OK;
        LOGGER.info("Worker {} liveness={} readiness={} ready={}",
                worker.workerId(), health.status(), readiness.status(), ready);
        return new ProbeSummary(worker.workerId(), health.status(), readiness.status(), ready);
    }

    private ProbeSummary checkWorkerOnNode(NodeInventory.Node node) throws IOException, InterruptedException {
        String directBase = "http://" + node.address() + ":" + WORKER_DEFAULT_PORT;
        String localBase = "http://localhost:" + WORKER_DEFAULT_PORT;
        CheckedClient.Response health = probeWithSshFallback(
                directBase + HEALTH, node.name(), WORKER_SERVICE, localBase + HEALTH);
        Stage3HeaderChecks.assertHealthResponse(health, node.name() + "-worker");

        CheckedClient.Response readiness = probeWithSshFallback(
                directBase + READY_QUERY, node.name(), WORKER_SERVICE, localBase + READY_QUERY);
        Stage3HeaderChecks.assertReadinessResponse(readiness, node.name() + "-worker");
        return new ProbeSummary(node.name() + "-worker", health.status(), readiness.status(), readiness.status() == HTTP_OK);
    }

    private ProbeSummary checkDirectLocalhostWorker() throws IOException, InterruptedException {
        String base = "http://localhost:" + WORKER_DEFAULT_PORT;
        CheckedClient.Response health = client.getRaw(base + HEALTH);
        Stage3HeaderChecks.assertHealthResponse(health, WORKER_SERVICE);
        CheckedClient.Response readiness = client.getRaw(base + READY_QUERY);
        Stage3HeaderChecks.assertReadinessResponse(readiness, WORKER_SERVICE);
        return new ProbeSummary(WORKER_SERVICE, health.status(), readiness.status(), readiness.status() == HTTP_OK);
    }

    private List<ProbeSummary> checkControlInstances() throws IOException, InterruptedException {
        List<ProbeSummary> results = new ArrayList<>();
        if (inventory.isPresent()) {
            List<NodeInventory.Node> controlNodes = inventory.get().nodes().stream().limit(MAX_CONTROL_NODES).toList();
            for (NodeInventory.Node node : controlNodes) {
                String target = "control-" + node.name();
                CheckedClient.Response health = probeWithSshFallback(
                        "http://" + node.address() + ":" + CONTROL_DEFAULT_PORT + HEALTH,
                        node.name(),
                        CONTROL_SERVICE,
                        "http://localhost:" + CONTROL_DEFAULT_PORT + HEALTH);
                Stage3HeaderChecks.assertHealthResponse(health, target);
                results.add(new ProbeSummary(target, health.status(), null, false));
            }
            return results;
        }
        CheckedClient.Response health = client.getRaw("http://localhost:" + CONTROL_DEFAULT_PORT + HEALTH);
        Stage3HeaderChecks.assertHealthResponse(health, CONTROL_SERVICE);
        results.add(new ProbeSummary(CONTROL_SERVICE, health.status(), null, false));
        return results;
    }

    private CheckedClient.Response probeWithSshFallback(
            String directUrl, String nodeName, String service, String containerLocalUrl)
            throws IOException, InterruptedException {
        try {
            return client.getRaw(directUrl);
        } catch (IOException directFailure) {
            if (insideCompose.isPresent() && inventory.isPresent()) {
                Optional<NodeInventory.Node> node = inventory.get().find(nodeName);
                if (node.isPresent()) {
                    LOGGER.debug("Direct probe to {} failed ({}); falling back to SSH on node {}",
                            directUrl, directFailure.getMessage(), nodeName);
                    return insideCompose.get().getRaw(node.get(), service, containerLocalUrl);
                }
            }
            throw new IOException("Direct HTTP probe to " + directUrl + " failed (" + directFailure.getMessage()
                    + ") and no SSH fallback node '" + nodeName + "' is configured in " + NodeInventory.DEFAULT_FILE,
                    directFailure);
        }
    }

    private List<WorkerDiscovery.WorkerEndpoint> discoverWorkersOrEmpty() throws InterruptedException {
        try {
            return discovery.listWorkers();
        } catch (IOException unavailable) {
            LOGGER.warn("Could not list workers via /control/workers ({}); using inventory/direct fallback",
                    unavailable.getMessage());
            return List.of();
        }
    }
}
