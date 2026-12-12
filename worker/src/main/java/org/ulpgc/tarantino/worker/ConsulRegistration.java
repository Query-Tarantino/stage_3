package org.ulpgc.tarantino.worker;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.startup.Startup;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The two services of this worker in the Consul agent of its node (SPEC §12.1): {@code tarantino-worker}, checked on
 * {@code /health}, and {@code tarantino-query}, checked on {@code /ready/query}, each at {@code TARANTINO_ADVERTISE_HOST}
 * and its port, with its {@code worker_id}, {@code node} and {@code design}. It only reads its own services from the
 * agent, to register again one the agent dropped, and never asks it who else exists.
 */
final class ConsulRegistration {

    static final String WORKER_SERVICE = "tarantino-worker";
    static final String QUERY_SERVICE = "tarantino-query";

    private static final Logger LOGGER = LoggerFactory.getLogger(ConsulRegistration.class);
    private static final String QUERY_ID_SUFFIX = "-query";
    private static final String HEALTH_PATH = "/health";
    private static final String READY_QUERY_PATH = "/ready/query";
    private static final String REGISTER_PATH = "/v1/agent/service/register";
    private static final String SERVICES_PATH = "/v1/agent/services";
    private static final String DEREGISTER_PATH = "/v1/agent/service/deregister/";
    private static final String CHECK_URL = "http://%s:%d%s";
    private static final String CHECK_TIMEOUT = "1s";
    private static final String DEREGISTER_CRITICAL_AFTER = "10m";
    private static final String SECONDS = "s";
    private static final String WORKER_ID = "worker_id";
    private static final String NODE = "node";
    private static final String DESIGN = "design";
    private static final Duration AGENT_TIMEOUT = Duration.ofSeconds(5);
    private static final int OK = 200;

    private final HttpClient client;
    private final URI agent;
    private final List<Service> services;

    ConsulRegistration(HttpClient client, URI agent, List<Service> services) {
        this.client = client;
        this.agent = agent;
        this.services = services;
    }

    /** The registration in the agent of {@code TARANTINO_CONSUL}, or none without it: then nothing is registered (SPEC §4.7). */
    static Optional<ConsulRegistration> of(TarantinoConfig config) {
        return config.consul().map(URI::create)
                .map(agent -> new ConsulRegistration(HttpClient.newHttpClient(), agent, services(config)));
    }

    /** Both services of SPEC §12.1 for this worker, with its address, its port, its metadata and their checks. */
    static List<Service> services(TarantinoConfig config) {
        String workerId = config.identity().workerId();
        Map<String, String> meta = Map.of(WORKER_ID, workerId, NODE, config.identity().node(),
                DESIGN, config.indexDesign().variableValue());
        return List.of(service(config, workerId, WORKER_SERVICE, meta, HEALTH_PATH),
                service(config, workerId + QUERY_ID_SUFFIX, QUERY_SERVICE, meta, READY_QUERY_PATH));
    }

    /** Registers both services, each retried until the agent answers (SPEC §12.1). */
    void register() {
        services.forEach(service -> Startup.retry("register " + service.id() + " in Consul", () -> register(service)));
        LOGGER.info("Registered {} in the Consul agent {}", services.stream().map(Service::id).toList(), agent);
    }

    /**
     * Registers again each of its services the agent no longer lists, leaving the ones it lists and their checks as they
     * are (SPEC §12.1). A failure is only logged: the next call tries again.
     */
    synchronized void restoreMissing() {
        try {
            JsonNode registered = TarantinoJson.read(send(HttpRequest.newBuilder(agent.resolve(SERVICES_PATH)).GET()), JsonNode.class);
            services.stream().filter(service -> !registered.has(service.id())).forEach(this::register);
        } catch (RuntimeException e) {
            LOGGER.warn("Could not restore the services of this worker in the Consul agent {}: {}", agent, e.getMessage());
        }
    }

    private void register(Service service) {
        send(HttpRequest.newBuilder(agent.resolve(REGISTER_PATH)).PUT(HttpRequest.BodyPublishers.ofString(TarantinoJson.write(service))));
    }

    /** Deregisters both services, as a worker that stops in order does (SPEC §12.1). A failure is only logged. */
    synchronized void deregister() {
        services.forEach(this::deregister);
    }

    private void deregister(Service service) {
        try {
            send(HttpRequest.newBuilder(agent.resolve(DEREGISTER_PATH + service.id())).PUT(HttpRequest.BodyPublishers.noBody()));
        } catch (RuntimeException e) {
            LOGGER.warn("Could not deregister {} from the Consul agent {}: {}", service.id(), agent, e.getMessage());
        }
    }

    private String send(HttpRequest.Builder request) {
        try {
            HttpResponse<String> answer = client.send(request.timeout(AGENT_TIMEOUT).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (answer.statusCode() != OK) {
                throw new IllegalStateException("the agent answered " + answer.statusCode() + ": " + answer.body());
            }
            return answer.body();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while calling the agent", e);
        }
    }

    private static Service service(TarantinoConfig config, String id, String name, Map<String, String> meta, String checkPath) {
        String host = config.advertisedHost();
        Check check = new Check(CHECK_URL.formatted(host, config.port(), checkPath), config.check().toSeconds() + SECONDS,
                CHECK_TIMEOUT, DEREGISTER_CRITICAL_AFTER);
        return new Service(id, name, host, config.port(), meta, check);
    }

    /** A service in the agent's own field names, which keep their case whatever the mapper's naming. */
    record Service(@JsonProperty("ID") String id, @JsonProperty("Name") String name,
                   @JsonProperty("Address") String address, @JsonProperty("Port") int port,
                   @JsonProperty("Meta") Map<String, String> meta, @JsonProperty("Check") Check check) {
    }

    /** The HTTP check of a service: every {@code TARANTINO_CHECK_SECONDS}, 1 s timeout, removed after ten minutes critical. */
    record Check(@JsonProperty("HTTP") String http, @JsonProperty("Interval") String interval,
                 @JsonProperty("Timeout") String timeout,
                 @JsonProperty("DeregisterCriticalServiceAfter") String deregisterCriticalServiceAfter) {
    }
}
