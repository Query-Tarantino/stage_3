package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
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
import org.ulpgc.tarantino.devops.deployment.adapters.peer.HttpRegistryClient;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.HostedGroupRegistry;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PeerJobsApiTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final OperationName PAUSE = OperationName.parse("deployment.node-pause");
    private static final OperationName SAMPLES = OperationName.parse("monitor.node-samples");

    @TempDir
    Path root;

    private final List<Javalin> servers = new ArrayList<>();
    private final HttpClient http = HttpClient.newHttpClient();
    private String groupId;

    @AfterEach
    void stop() {
        servers.forEach(Javalin::stop);
    }

    @Test
    void runsANodeOperationForTheOperatorMachineAndShowsItsJobAndLog() throws Exception {
        int nodePort = group(LOOPBACK);

        HttpResponse<String> started = post(nodePort, "/peer/operations/deployment.node-pause", "{\"group_id\": \"" + groupId + "\", \"arguments\": []}");
        String jobId = started.body().replaceAll(".*\"job_id\":\"([0-9a-f-]{36})\".*", "$1");
        awaitEnd(nodePort, jobId);

        assertEquals(202, started.statusCode());
        assertTrue(get(nodePort, "/peer/jobs/" + jobId + "/log").body().contains("pause n1"));
        assertEquals(400, post(nodePort, "/peer/operations/deployment.seat-down", "{\"group_id\": \"" + groupId + "\"}").statusCode());
    }

    @Test
    void stopsARecordingTheOperatorMachineStartedOnlyWhileItRuns() throws Exception {
        int nodePort = group(LOOPBACK);

        String jobId = post(nodePort, "/peer/operations/monitor.node-samples", "{\"group_id\": \"" + groupId + "\", \"arguments\": [\"host\"]}")
                .body().replaceAll(".*\"job_id\":\"([0-9a-f-]{36})\".*", "$1");
        HttpResponse<String> stopped = delete(nodePort, "/peer/jobs/" + jobId);
        awaitEnd(nodePort, jobId);

        assertEquals(202, stopped.statusCode());
        assertTrue(get(nodePort, "/peer/jobs/" + jobId).body().contains("\"exit_code\":130"));
        assertEquals(404, delete(nodePort, "/peer/jobs/" + jobId).statusCode());
    }

    @Test
    void refusesAComputerThatIsNotTheOperatorMachine() throws Exception {
        int nodePort = group("10.9.9.9");

        HttpResponse<String> refused = post(nodePort, "/peer/operations/deployment.node-pause", "{\"group_id\": \"" + groupId + "\", \"arguments\": []}");

        assertEquals(403, refused.statusCode());
        assertTrue(refused.body().contains("NOT_A_MEMBER"), refused.body());
    }

    private int group(String operatorAddress) throws IOException {
        int registryPort = freePort();
        Enrollment operator = computer("operator", operatorAddress, registryPort);
        servers.add(PeerServer.start(registryPort, List.of(new PeerApi(registryOf("operator"), Clock.systemUTC())::register)).orElseThrow());
        Group created = operator.create("A");
        groupId = created.groupId();
        operator.claim(Seat.OPERATOR);
        int nodePort = freePort();
        Enrollment node = computer("node", LOOPBACK, nodePort);
        node.join(LOOPBACK + ":" + registryPort + "/" + groupId);
        node.claim(Seat.N1);
        JobRunner jobs = new JobRunner(new OperationCatalog(List.of(new PauseOperation(), new RecordingOperation())), new FileJobStore(root.resolve("node")), Clock.systemUTC());
        servers.add(PeerServer.start(nodePort, List.of(new PeerJobsApi(node, Set.of(PAUSE, SAMPLES), jobs, new FileJobStore(root.resolve("node")))::register)).orElseThrow());
        return nodePort;
    }

    private Enrollment computer(String name, String address, int peerPort) throws IOException {
        Path home = Files.createDirectories(root.resolve(name));
        FileMachineStore machines = new FileMachineStore(home);
        return new Enrollment(new LocalMachine(machines.identity(), name, address), peerPort, machines, registryOf(name), new HttpRegistryClient(), Clock.systemUTC());
    }

    private HostedGroupRegistry registryOf(String name) {
        return new HostedGroupRegistry(new FileRegistryStore(root.resolve(name)));
    }

    private void awaitEnd(int port, String jobId) throws Exception {
        for (int attempt = 0; attempt < 50 && get(port, "/peer/jobs/" + jobId).body().contains("RUNNING"); attempt++) {
            Thread.sleep(100);
        }
    }

    private HttpResponse<String> post(int port, String path, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + port + path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(int port, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + port + path)).DELETE().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(int port, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + port + path)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static int freePort() throws IOException {
        try (ServerSocket free = new ServerSocket(0)) {
            return free.getLocalPort();
        }
    }

    private static final class RecordingOperation implements Operation {
        @Override
        public OperationName name() {
            return SAMPLES;
        }

        @Override
        public String usage() {
            return SAMPLES.toString();
        }

        @Override
        public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
            Thread.sleep(Long.MAX_VALUE);
            return 0;
        }
    }

    private static final class PauseOperation implements Operation {
        @Override
        public OperationName name() {
            return PAUSE;
        }

        @Override
        public String usage() {
            return PAUSE.toString();
        }

        @Override
        public int run(List<String> arguments, OperationOutput output) {
            output.line("pause n1 at 2026-12-10T10:00:00.000Z");
            return 0;
        }
    }
}
