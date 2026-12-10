package org.ulpgc.tarantino.devops.deployment.adapters;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.MongoException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import org.bson.Document;
import org.ulpgc.tarantino.devops.deployment.ports.QuorumProbe;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** The group's MongoDB and Consul asked over the LAN (SPEC §2.4). */
public final class NetworkQuorumProbe implements QuorumProbe {

    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final int CONSUL_PORT = 8500;
    private static final int OK = 200;
    private static final String NO_LEADER = "\"\"";

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    @Override
    public boolean answers(String host, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), (int) TIMEOUT.toMillis());
            return true;
        } catch (IOException silent) {
            return false;
        }
    }

    @Override
    public boolean consulHasLeader(List<String> servers) {
        return servers.stream().anyMatch(this::hasLeader);
    }

    @Override
    public boolean mongoHasPrimary(String uri) {
        MongoClientSettings settings = MongoClientSettings.builder().applyConnectionString(new ConnectionString(uri))
                .applyToClusterSettings(cluster -> cluster.serverSelectionTimeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS))
                .applyToSocketSettings(socket -> socket.connectTimeout((int) TIMEOUT.toMillis(), TimeUnit.MILLISECONDS))
                .build();
        try (MongoClient mongo = MongoClients.create(settings)) {
            return mongo.getDatabase("admin").runCommand(new Document("hello", 1)).getBoolean("isWritablePrimary", false);
        } catch (MongoException noPrimary) {
            return false;
        }
    }

    private boolean hasLeader(String server) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://" + server + ":" + CONSUL_PORT + "/v1/status/leader")).timeout(TIMEOUT).GET().build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == OK && !response.body().isBlank() && !response.body().strip().equals(NO_LEADER);
        } catch (IOException silent) {
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
