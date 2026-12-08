package org.ulpgc.tarantino.bench.integrity;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.bench.recovery.MovingClock;
import org.ulpgc.tarantino.common.model.WorkerAddress;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GridSettlementTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String VERSION = "g1-b28-3f2a9c1e";
    private static final Instant START = Instant.parse("2026-12-09T10:00:00Z");
    private static final Duration PHASE_TIMEOUT = Duration.ofMinutes(1);
    private static final int MIGRATING_ANSWERS = 3;

    private final MovingClock clock = new MovingClock(START);
    private final AtomicInteger placementsAsked = new AtomicInteger();
    private HttpServer settledMember;
    private HttpServer migratingMember;
    private GridSettlement settlement;

    @BeforeEach
    void startTwoMembers() throws IOException {
        settledMember = member(exchange -> answer(exchange, placement(true, VERSION)));
        migratingMember = member(exchange -> answer(exchange,
                placementsAsked.incrementAndGet() > MIGRATING_ANSWERS ? placement(true, VERSION) : placement(false, VERSION)));
        settlement = new GridSettlement(new HttpInstances(new WorkerRequests(HttpClient.newHttpClient(), Duration.ofSeconds(5))),
                clock, clock.pause(), PHASE_TIMEOUT);
    }

    @AfterEach
    void stopTheMembers() {
        settledMember.stop(0);
        migratingMember.stop(0);
    }

    @Test
    void asksEveryFiveSecondsUntilEveryMemberIsClusterSafeOnThePublishedVersion() {
        settlement.await(List.of(address("n1-w1", settledMember), address("n2-w1", migratingMember)), VERSION);

        assertEquals(START.plus(GridSettlement.POLL.multipliedBy(MIGRATING_ANSWERS)), clock.instant());
    }

    @Test
    void failsTheCheckNamingTheMembersThatNeverSettledInTheTimeOfAPhase() {
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> settlement.await(List.of(address("n1-w1", settledMember), address("n2-w1", migratingMember)), "g1-b29-3f2a9c1e"));

        assertTrue(failure.getMessage().endsWith("[n1-w1, n2-w1]"), failure.getMessage());
        assertEquals(START.plus(PHASE_TIMEOUT), clock.instant());
    }

    private static String placement(boolean clusterSafe, String indexVersion) {
        return "{\"index_version\": \"" + indexVersion + "\", \"local\": null, \"grid\": {\"cluster_safe\": " + clusterSafe + "}}";
    }

    private static HttpServer member(Answering answering) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.createContext("/internal/placement", answering::answer);
        server.start();
        return server;
    }

    private static WorkerAddress address(String workerId, HttpServer server) {
        return new WorkerAddress(workerId, workerId.substring(0, 2), LOOPBACK, server.getAddress().getPort());
    }

    private static void answer(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @FunctionalInterface
    private interface Answering {
        void answer(HttpExchange exchange) throws IOException;
    }
}
