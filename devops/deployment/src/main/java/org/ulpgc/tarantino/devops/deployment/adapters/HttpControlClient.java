package org.ulpgc.tarantino.devops.deployment.adapters;

import com.fasterxml.jackson.databind.JsonNode;
import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.MongoException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import org.bson.Document;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterRoles;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterWorker;
import org.ulpgc.tarantino.devops.deployment.ports.ControlClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import java.util.stream.StreamSupport;

/** {@code /control/status}, {@code /control/workers} and the roles route on port 8081 of the gateways, the first that answers (SPEC §6.5). */
public final class HttpControlClient implements ControlClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final int OPERATIONS_PORT = 8081;
    private static final int OK = 200;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    @Override
    public ClusterRoles roles(List<String> gateways, String mongoUri) {
        JsonNode status = get(gateways, "/control/status");
        List<ClusterWorker> workers = workers(gateways);
        String leader = status.path("leader").isTextual() ? status.path("leader").asText() : null;
        return ClusterRoles.of(status.path("design").asText(), leader, primary(mongoUri), workers);
    }

    @Override
    public List<ClusterWorker> workers(List<String> gateways) {
        return StreamSupport.stream(get(gateways, "/control/workers").path("workers").spliterator(), false)
                .map(worker -> TarantinoJson.mapper().convertValue(worker, ClusterWorker.class)).toList();
    }

    @Override
    public ClusterWorker assign(List<String> gateways, String workerId, List<String> roles) {
        String body = TarantinoJson.write(Map.of("roles", roles));
        return TarantinoJson.mapper().convertValue(send(gateways, "/control/workers/" + workerId + "/roles",
                builder -> builder.PUT(HttpRequest.BodyPublishers.ofString(body)).header("Content-Type", "application/json")), ClusterWorker.class);
    }

    private JsonNode get(List<String> gateways, String path) {
        return send(gateways, path, HttpRequest.Builder::GET);
    }

    private JsonNode send(List<String> gateways, String path, UnaryOperator<HttpRequest.Builder> method) {
        IOException last = new IOException("No gateway of the group is known yet");
        for (String gateway : gateways) {
            HttpRequest request = method.apply(HttpRequest.newBuilder(URI.create("http://" + gateway + ":" + OPERATIONS_PORT + path)).timeout(TIMEOUT)).build();
            try {
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == OK) {
                    return TarantinoJson.read(response.body(), JsonNode.class);
                }
                last = new IOException(path + " answered " + response.statusCode() + " on " + gateway);
            } catch (IOException unreachable) {
                last = unreachable;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new UncheckedIOException(new IOException("Interrupted", interrupted));
            }
        }
        throw new UncheckedIOException("control does not answer through the gateways " + gateways, last);
    }

    private static String primary(String mongoUri) {
        MongoClientSettings settings = MongoClientSettings.builder().applyConnectionString(new ConnectionString(mongoUri))
                .applyToClusterSettings(cluster -> cluster.serverSelectionTimeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).build();
        try (MongoClient mongo = MongoClients.create(settings)) {
            return mongo.getDatabase("admin").runCommand(new Document("hello", 1)).getString("primary");
        } catch (MongoException noPrimary) {
            return null;
        }
    }
}
