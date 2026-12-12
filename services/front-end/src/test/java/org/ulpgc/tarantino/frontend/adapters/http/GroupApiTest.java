package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.adapters.FileJobStore;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.core.commands.OperationCatalog;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.adapters.FileMachineStore;
import org.ulpgc.tarantino.devops.deployment.adapters.FileRegistryStore;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.SeatDownOperation;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.HttpRegistryClient;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.GroupDirectory;
import org.ulpgc.tarantino.devops.deployment.commands.HostedGroupRegistry;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroupApiTest {

    @TempDir
    Path home;

    private final HttpClient client = HttpClient.newHttpClient();
    private Enrollment enrollment;
    private Javalin server;
    private URI base;

    @BeforeEach
    void start() throws IOException {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        FileMachineStore machines = new FileMachineStore(home);
        enrollment = new Enrollment(new LocalMachine(machines.identity(), "node-pc", "10.0.0.11"), 7071, machines,
                new HostedGroupRegistry(new FileRegistryStore(home)), new HttpRegistryClient(), Clock.systemUTC());
        FileJobStore jobs = new FileJobStore(home.resolve("desktop"));
        OperationCatalog catalog = new OperationCatalog(List.of(new SeatDown()));
        server = WebServer.start(port, List.of(new GroupApi(enrollment, new GroupDirectory(Clock.systemUTC()),
                new JobRunner(catalog, jobs, Clock.systemUTC()), jobs)::register));
        base = URI.create("http://127.0.0.1:" + port);
    }

    @AfterEach
    void stop() {
        server.stop();
        client.close();
    }

    @Test
    void createsTheFirstFreeGroupAndShowsItsCode() throws Exception {
        HttpResponse<String> created = send("POST", "/api/group", "{}");
        HttpResponse<String> view = send("GET", "/api/group", null);

        assertEquals(200, created.statusCode());
        assertTrue(created.body().contains("\"name\":\"A\""));
        assertTrue(view.body().contains("\"code\":\"10.0.0.11:7071/"));
        assertTrue(view.body().contains("\"name_for_new_group\":\"A\""));
    }

    @Test
    void refusesAJoinWithoutACodeAndASeatThatDoesNotExist() throws Exception {
        send("POST", "/api/group", "{}");

        HttpResponse<String> noCode = send("POST", "/api/group/join", "{\"code\": \" \"}");
        HttpResponse<String> noSeat = send("PUT", "/api/group/seat", "{\"seat\": \"n9\"}");

        assertEquals(400, noCode.statusCode());
        assertTrue(noCode.body().contains("\"code\":\"MISSING_PARAMETER\""));
        assertEquals(400, noSeat.statusCode());
        assertTrue(noSeat.body().contains("\"parameter\":\"seat\""));
    }

    @Test
    void retriesOnlyAFailedSeatAndThenPreparesItAgain() throws Exception {
        send("POST", "/api/group", "{}");
        HttpResponse<String> claimed = send("PUT", "/api/group/seat", "{\"seat\": \"N1\"}");

        assertTrue(claimed.body().contains("\"seat_state\":\"PREPARING\""));
        assertEquals(400, send("POST", "/api/group/seat/retry", "{}").statusCode());

        enrollment.report(SeatState.FAILED, List.of());
        HttpResponse<String> retried = send("POST", "/api/group/seat/retry", "{}");

        assertEquals(200, retried.statusCode());
        assertTrue(retried.body().contains("\"seat_state\":\"PREPARING\""));
    }

    @Test
    void leavesANodeSeatThroughSeatDown() throws Exception {
        send("POST", "/api/group", "{}");
        send("PUT", "/api/group/seat", "{\"seat\": \"N1\"}");

        HttpResponse<String> left = send("DELETE", "/api/group/seat", null);

        assertEquals(202, left.statusCode());
        assertTrue(left.body().contains("\"operation\":\"deployment.seat-down\""));
    }

    @Test
    void leavesTheOperatorSeatAtOnce() throws Exception {
        send("POST", "/api/group", "{}");
        send("PUT", "/api/group/seat", "{\"seat\": \"OPERATOR\"}");

        HttpResponse<String> left = send("DELETE", "/api/group/seat", null);

        assertEquals(200, left.statusCode());
        assertTrue(left.body().contains("\"seat\":null"));
    }

    private HttpResponse<String> send(String method, String path, String body) throws IOException, InterruptedException {
        HttpRequest.BodyPublisher content = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest request = HttpRequest.newBuilder(base.resolve(path)).method(method, content).header("Content-Type", "application/json").build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** A seat-down that releases nothing: the job the route starts is what the test looks at. */
    private static final class SeatDown implements Operation {

        @Override
        public OperationName name() {
            return SeatDownOperation.NAME;
        }

        @Override
        public String usage() {
            return name().toString();
        }

        @Override
        public boolean changesDeployment() {
            return true;
        }

        @Override
        public int run(List<String> arguments, OperationOutput output) {
            return 0;
        }
    }
}
