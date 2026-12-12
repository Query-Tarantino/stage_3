package org.ulpgc.tarantino.devops.deployment.adapters.peer;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HttpNodeFleetTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final int UNUSED_PORT = 1;
    private static final Duration POLL = Duration.ofMillis(10);
    private static final OperationName TEARDOWN = OperationName.parse("deployment.node-teardown");

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private HttpServer node;

    @BeforeEach
    void startTheNodesPeerApi() throws IOException {
        node = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        node.createContext("/peer/operations/", exchange -> answer(exchange, 202, "{\"job_id\":\"job-1\"}"));
        node.createContext("/peer/jobs/job-1", exchange -> answer(exchange, 200,
                exchange.getRequestURI().getPath().endsWith("/log") ? "torn down n1\n" : "{\"status\":\"SUCCEEDED\",\"exit_code\":0}"));
        node.start();
    }

    @AfterEach
    void stopTheNode() {
        node.stop(0);
    }

    @Test
    void reachesAMemberOnThePeerPortItReported() throws InterruptedException {
        HttpNodeFleet fleet = new HttpNodeFleet(UNUSED_PORT, POLL);
        Member n1 = member(node.getAddress().getPort());
        List<String> lines = new ArrayList<>();

        String jobId = fleet.start(n1, "group-a", TEARDOWN, List.of());
        int exit = fleet.await(n1, jobId, lines::add);

        assertEquals("job-1", jobId);
        assertEquals(0, exit);
        assertEquals(List.of("torn down n1"), lines);
        assertEquals("POST /peer/operations/deployment.node-teardown", requests.getFirst());
    }

    @Test
    void reachesAMemberThatReportedNoPeerPortOnTheFleetsOwn() {
        HttpNodeFleet fleet = new HttpNodeFleet(node.getAddress().getPort(), POLL);

        assertEquals("job-1", fleet.start(member(0), "group-a", TEARDOWN, List.of()));
    }

    private static Member member(int peerPort) {
        return new Member("pc-1", "pc-1", LOOPBACK, Instant.now(), Seat.N1, SeatState.RUNNING, List.of(), peerPort);
    }

    private void answer(HttpExchange exchange, int status, String body) throws IOException {
        requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
