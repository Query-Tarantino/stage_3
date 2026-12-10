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

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminApiTest {

    static {
        System.setProperty("jdk.httpclient.allowRestrictedHeaders", "host");
    }

    private static final OperationName DEPLOY = OperationName.parse("deployment.deploy");

    @TempDir
    Path home;

    private final CountDownLatch release = new CountDownLatch(1);
    private final HttpClient client = HttpClient.newHttpClient();
    private Javalin server;
    private URI base;

    @BeforeEach
    void start() throws IOException {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        FileJobStore store = new FileJobStore(home);
        OperationCatalog catalog = new OperationCatalog(List.of(deploy()));
        server = WebServer.start(port, List.of(new AdminApi(catalog, new JobRunner(catalog, store, Clock.systemUTC()), store)::register));
        base = URI.create("http://127.0.0.1:" + port);
    }

    @AfterEach
    void stop() {
        release.countDown();
        server.stop();
    }

    @Test
    void startsAJobAndRefusesASecondDeploymentChangeOfTheSameGroup() throws Exception {
        HttpResponse<String> started = post("/api/operations/deployment.deploy", "{\"arguments\": [\"local\", \"W4\"], \"group\": \"A\"}", null);
        HttpResponse<String> busy = post("/api/operations/deployment.deploy", "{\"group\": \"A\"}", null);

        assertEquals(202, started.statusCode());
        assertTrue(started.body().contains("\"status\":\"RUNNING\""));
        assertEquals(409, busy.statusCode());
        assertTrue(busy.body().contains("\"code\":\"GROUP_BUSY\""));
        String jobId = started.body().replaceAll(".*\"job_id\":\"([^\"]+)\".*", "$1");
        assertEquals(200, get("/api/jobs/" + jobId, "127.0.0.1:" + base.getPort()).statusCode());
    }

    @Test
    void answersNotFoundForAJobItNeverRanAndBadRequestForAnUnknownOperation() throws Exception {
        assertEquals(404, get("/api/jobs/6f1c1a7e-0000-4000-8000-000000000009", "127.0.0.1:" + base.getPort()).statusCode());
        assertEquals(400, post("/api/operations/deployment.unknown", "{}", null).statusCode());
    }

    @Test
    void refusesAnotherHostAndAChangeSentFromAnotherOrigin() throws Exception {
        assertEquals(403, get("/api/jobs", "attacker.example:" + base.getPort()).statusCode());
        assertEquals(403, post("/api/operations/deployment.deploy", "{\"group\": \"B\"}", "http://attacker.example").statusCode());
        assertEquals(202, post("/api/operations/deployment.deploy", "{\"group\": \"B\"}", base.toString()).statusCode());
    }

    private HttpResponse<String> get(String path, String host) throws Exception {
        return client.send(HttpRequest.newBuilder(base.resolve(path)).header("Host", host).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String body, String origin) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(base.resolve(path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (origin != null) {
            request.header("Origin", origin);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private Operation deploy() {
        return new Operation() {
            @Override
            public OperationName name() {
                return DEPLOY;
            }

            @Override
            public String usage() {
                return "deployment.deploy <design> <configuration>";
            }

            @Override
            public boolean changesDeployment() {
                return true;
            }

            @Override
            public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
                release.await();
                return 0;
            }
        };
    }
}
