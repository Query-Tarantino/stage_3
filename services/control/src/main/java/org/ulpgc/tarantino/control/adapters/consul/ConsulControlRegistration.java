package org.ulpgc.tarantino.control.adapters.consul;

import com.fasterxml.jackson.annotation.JsonProperty;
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
import java.util.Map;
import java.util.Optional;

/**
 * The service {@code tarantino-control} of this {@code control} instance in the Consul agent of its node (SPEC §12.1):
 * id {@code control-<node>}, checked on {@code /health}, at {@code TARANTINO_ADVERTISE_HOST} and its port, with its
 * {@code worker_id}, {@code node} and {@code design}. It feeds the upstream of {@code /control/} and only writes to the
 * agent, never reads.
 */
public final class ConsulControlRegistration {

    static final String CONTROL_SERVICE = "tarantino-control";

    private static final Logger LOGGER = LoggerFactory.getLogger(ConsulControlRegistration.class);
    private static final String HEALTH_PATH = "/health";
    private static final String REGISTER_PATH = "/v1/agent/service/register";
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
    private final Service service;

    ConsulControlRegistration(HttpClient client, URI agent, Service service) {
        this.client = client;
        this.agent = agent;
        this.service = service;
    }

    /** The registration in the agent of {@code TARANTINO_CONSUL}, or none without it: then nothing is registered (SPEC §4.7). */
    public static Optional<ConsulControlRegistration> of(TarantinoConfig config) {
        return config.consul().map(URI::create)
                .map(agent -> new ConsulControlRegistration(HttpClient.newHttpClient(), agent, service(config)));
    }

    static Service service(TarantinoConfig config) {
        String controlId = config.controlIdentity().workerId();
        String host = config.advertisedHost();
        Check check = new Check(CHECK_URL.formatted(host, config.port(), HEALTH_PATH), config.check().toSeconds() + SECONDS,
                CHECK_TIMEOUT, DEREGISTER_CRITICAL_AFTER);
        Map<String, String> meta = Map.of(WORKER_ID, controlId, NODE, config.controlIdentity().node(),
                DESIGN, config.indexDesign().variableValue());
        return new Service(controlId, CONTROL_SERVICE, host, config.port(), meta, check);
    }

    /** Registers the service, retried until the agent answers (SPEC §12.1). */
    public void register() {
        Startup.retry("register " + service.id() + " in Consul", () -> send(HttpRequest.newBuilder(agent.resolve(REGISTER_PATH))
                .PUT(HttpRequest.BodyPublishers.ofString(TarantinoJson.write(service)))));
        LOGGER.info("Registered {} in the Consul agent {}", service.id(), agent);
    }

    /** Deregisters the service, as a {@code control} that stops in order does (SPEC §12.1). A failure is only logged. */
    public void deregister() {
        try {
            send(HttpRequest.newBuilder(agent.resolve(DEREGISTER_PATH + service.id())).PUT(HttpRequest.BodyPublishers.noBody()));
            LOGGER.info("Deregistered {} from the Consul agent {}", service.id(), agent);
        } catch (RuntimeException e) {
            LOGGER.warn("Could not deregister {} from the Consul agent {}: {}", service.id(), agent, e.getMessage());
        }
    }

    private void send(HttpRequest.Builder request) {
        try {
            HttpResponse<String> answer = client.send(request.timeout(AGENT_TIMEOUT).build(), HttpResponse.BodyHandlers.ofString());
            if (answer.statusCode() != OK) {
                throw new IllegalStateException("the agent answered " + answer.statusCode() + ": " + answer.body());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while calling the agent", e);
        }
    }

    /** The service in the agent's own field names, which keep their case whatever the mapper's naming. */
    record Service(@JsonProperty("ID") String id, @JsonProperty("Name") String name,
                   @JsonProperty("Address") String address, @JsonProperty("Port") int port,
                   @JsonProperty("Meta") Map<String, String> meta, @JsonProperty("Check") Check check) {
    }

    /** Its HTTP check: every {@code TARANTINO_CHECK_SECONDS}, 1 s timeout, removed after ten minutes critical. */
    record Check(@JsonProperty("HTTP") String http, @JsonProperty("Interval") String interval,
                 @JsonProperty("Timeout") String timeout,
                 @JsonProperty("DeregisterCriticalServiceAfter") String deregisterCriticalServiceAfter) {
    }
}
