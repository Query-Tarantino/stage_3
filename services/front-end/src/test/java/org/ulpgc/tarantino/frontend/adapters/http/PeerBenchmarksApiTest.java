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
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PeerBenchmarksApiTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final OperationName CAMPAIGN = OperationName.parse("integration-test.campaign");

    @TempDir
    Path root;

    private final List<Javalin> servers = new ArrayList<>();
    private final List<List<String>> ran = new CopyOnWriteArrayList<>();
    private final HttpClient http = HttpClient.newHttpClient();
    private String groupId;

    @AfterEach
    void stop() {
        servers.forEach(Javalin::stop);
    }

    @Test
    void plansAPackWithItsDryRunAndStartsItAsAJob() throws Exception {
        int port = operatorMachine(true);

        HttpResponse<String> plan = post(port, "{\"group_id\": \"" + groupId + "\", \"pack\": \"faults\", \"arguments\": [\"--design\", \"grid\"], \"dry_run\": true}");
        HttpResponse<String> started = post(port, "{\"group_id\": \"" + groupId + "\", \"pack\": \"faults\", \"arguments\": [], \"dry_run\": false}");
        awaitEnd(port);

        assertEquals(200, plan.statusCode(), plan.body());
        assertTrue(plan.body().contains("\"designs\":[\"grid\"]") && plan.body().contains("\"steps\":[\"faults grid 01-worker-kill\"]"), plan.body());
        assertEquals(202, started.statusCode(), started.body());
        assertEquals(List.of(List.of("--only", "faults", "--design", "grid", "--dry-run"), List.of("--only", "faults")), ran);
        assertTrue(get(port, "/peer/benchmarks").body().contains("integration-test.campaign"));
    }

    @Test
    void refusesAnUnknownPackArgumentsItsPackRefusesAndAComputerThatIsNotTheOperatorMachine() throws Exception {
        int operator = operatorMachine(true);
        String operatorsGroup = groupId;
        int node = operatorMachine(false);

        assertEquals(400, post(operator, "{\"group_id\": \"" + operatorsGroup + "\", \"pack\": \"everything\", \"dry_run\": true}").statusCode());
        assertEquals(400, post(operator, "{\"group_id\": \"" + operatorsGroup + "\", \"pack\": \"e2e\", \"arguments\": [], \"dry_run\": true}").statusCode());
        assertEquals(400, post(node, "{\"group_id\": \"" + groupId + "\", \"pack\": \"faults\", \"dry_run\": true}").statusCode());
        assertTrue(ran.isEmpty());
    }

    private int operatorMachine(boolean holdsTheOperatorSeat) throws IOException {
        int port = freePort();
        String name = holdsTheOperatorSeat ? "operator" : "node";
        Enrollment computer = computer(name, port);
        groupId = computer.create(holdsTheOperatorSeat ? "A" : "B").groupId();
        if (holdsTheOperatorSeat) {
            computer.claim(Seat.OPERATOR);
        }
        OperationCatalog catalog = new OperationCatalog(List.of(new CampaignDouble()));
        FileJobStore store = new FileJobStore(root.resolve(name).resolve("jobs"));
        JobRunner jobs = new JobRunner(catalog, store, Clock.systemUTC());
        servers.add(PeerServer.start(port, List.of(new PeerBenchmarksApi(computer, catalog, jobs, store, new RunFiles(root.resolve("distribution")))::register)).orElseThrow());
        return port;
    }

    private Enrollment computer(String name, int peerPort) throws IOException {
        Path home = Files.createDirectories(root.resolve(name));
        FileMachineStore machines = new FileMachineStore(home);
        return new Enrollment(new LocalMachine(machines.identity(), name, LOOPBACK), peerPort, machines, registryOf(name), new HttpRegistryClient(), Clock.systemUTC());
    }

    private HostedGroupRegistry registryOf(String name) {
        return new HostedGroupRegistry(new FileRegistryStore(root.resolve(name)));
    }

    private void awaitEnd(int port) throws Exception {
        for (int attempt = 0; attempt < 50 && get(port, "/peer/benchmarks").body().contains("RUNNING"); attempt++) {
            Thread.sleep(100);
        }
    }

    private HttpResponse<String> post(int port, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + port + PeerBenchmarksApi.BENCHMARKS)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(int port, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + port + path)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static int freePort() throws IOException {
        try (ServerSocket free = new ServerSocket(0)) {
            return free.getLocalPort();
        }
    }

    private final class CampaignDouble implements Operation {
        @Override
        public OperationName name() {
            return CAMPAIGN;
        }

        @Override
        public String usage() {
            return CAMPAIGN.toString();
        }

        @Override
        public int run(List<String> arguments, OperationOutput output) {
            ran.add(arguments);
            output.line("faults grid 01-worker-kill");
            return 0;
        }
    }
}
