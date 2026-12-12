package org.ulpgc.tarantino.frontend.adapters.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.deployment.adapters.FileMachineStore;
import org.ulpgc.tarantino.devops.deployment.adapters.FileRegistryStore;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.HttpRegistryClient;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.GroupDirectory;
import org.ulpgc.tarantino.devops.deployment.commands.HostedGroupRegistry;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BenchmarksApiTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String LATEST_JOB = "[{\"job_id\":\"job-7\",\"status\":\"RUNNING\",\"run_ids\":[\"run-1\"]}]";

    @TempDir
    Path home;

    private final HttpClient client = HttpClient.newHttpClient();
    private final List<String> sentToTheOperator = new CopyOnWriteArrayList<>();
    private HttpServer operatorPeerApi;
    private Enrollment enrollment;
    private Javalin server;
    private URI base;

    @BeforeEach
    void start() throws IOException {
        operatorPeerApi = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        operatorPeerApi.createContext("/peer/benchmarks", this::answerBenchmarks);
        operatorPeerApi.start();
        FileMachineStore machines = new FileMachineStore(home);
        enrollment = new Enrollment(new LocalMachine(machines.identity(), "operator-pc", LOOPBACK), operatorPeerApi.getAddress().getPort(),
                machines, new HostedGroupRegistry(new FileRegistryStore(home)), new HttpRegistryClient(), Clock.systemUTC());
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        server = WebServer.start(port, List.of(new BenchmarksApi(enrollment, new GroupDirectory(Clock.systemUTC()),
                operatorPeerApi.getAddress().getPort())::register));
        base = URI.create("http://" + LOOPBACK + ":" + port);
    }

    @AfterEach
    void stop() {
        server.stop();
        operatorPeerApi.stop(0);
        client.close();
    }

    @Test
    void showsItsGroupWithItsOperatorMachineAndItsLatestBenchmark() throws Exception {
        enrollment.create("A");
        enrollment.claim(Seat.OPERATOR);

        HttpResponse<String> groups = send("GET", "/api/benchmarks", null);

        assertEquals(200, groups.statusCode());
        assertTrue(groups.body().contains("\"operator\":\"127.0.0.1\""));
        assertTrue(groups.body().contains("\"job_id\":\"job-7\""));
        assertTrue(groups.body().contains("\"run_ids\":[\"run-1\"]"));
        assertFalse(groups.body().contains("\"six\""));
    }

    @Test
    void startsABenchmarkOnTheOperatorMachineInTheNameOfItsGroup() throws Exception {
        String groupId = enrollment.create("A").groupId();
        enrollment.claim(Seat.OPERATOR);

        HttpResponse<String> started = send("POST", "/api/benchmarks/" + groupId, "{\"pack\": \"faults\"}");

        assertEquals(202, started.statusCode());
        assertTrue(sentToTheOperator.getFirst().contains("\"group_id\":\"" + groupId + "\""));
        assertTrue(sentToTheOperator.getFirst().contains("\"pack\":\"faults\""));
    }

    @Test
    void refusesAGroupItDoesNotSeeAndAnswersUnavailableWithoutAnOperatorMachine() throws Exception {
        String groupId = enrollment.create("A").groupId();

        assertEquals(400, send("POST", "/api/benchmarks/another-group", "{}").statusCode());
        assertEquals(503, send("POST", "/api/benchmarks/" + groupId, "{}").statusCode());
    }

    private void answerBenchmarks(HttpExchange exchange) throws IOException {
        boolean starting = exchange.getRequestMethod().equals("POST");
        if (starting) {
            sentToTheOperator.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        }
        byte[] body = (starting ? "{\"job_id\":\"job-8\"}" : LATEST_JOB).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(starting ? 202 : 200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private HttpResponse<String> send(String method, String path, String body) throws IOException, InterruptedException {
        HttpRequest.BodyPublisher content = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest request = HttpRequest.newBuilder(base.resolve(path)).method(method, content).header("Content-Type", "application/json").build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
