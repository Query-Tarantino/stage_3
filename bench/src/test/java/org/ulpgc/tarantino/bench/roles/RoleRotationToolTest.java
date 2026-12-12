package org.ulpgc.tarantino.bench.roles;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.http.SearchHeaders;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RoleRotationToolTest {

    private static final Instant START = Instant.parse("2026-12-09T10:00:00Z");
    private static final int PUBLISHED_BY_ROUND_0 = 100;
    private static final String INDEX_VERSION = "g1-b2-0a1b2c3d";
    private static final String ROUND_1_SEARCHER = "n2-w1";
    private static final String TRACED = "1 ";

    @TempDir
    Path workload;

    private HttpServer cluster;
    private Map<String, String> environment;
    private final Map<String, List<String>> rolesActive = new ConcurrentHashMap<>();
    private final List<Integer> ingested = new CopyOnWriteArrayList<>();
    private final List<String> searches = new CopyOnWriteArrayList<>();
    private final AtomicReference<Instant> now = new AtomicReference<>(START);
    private final AtomicReference<String> serving = new AtomicReference<>(ROUND_1_SEARCHER);
    private final AtomicInteger probesUntilTheSearcher = new AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        Files.writeString(workload.resolve("tranche1_ids.txt"),
                IntStream.rangeClosed(1, 400).mapToObj(position -> String.valueOf(1000 + position)).collect(Collectors.joining("\n")));
        Files.writeString(workload.resolve("queries.txt"), "frequent: love\nlong: old man sea\nnonascii: cæsar\n");
        List.of("n1", "n2", "n3", "n4").forEach(node -> rolesActive.put(node + "-w1", List.of("crawler", "indexer", "query")));
        cluster = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        cluster.createContext("/control/workers", this::workers);
        cluster.createContext("/ingest/", exchange -> {
            ingested.add(Integer.parseInt(exchange.getRequestURI().getPath().substring("/ingest/".length())));
            answer(exchange, 202, "{}");
        });
        cluster.createContext("/control/status", exchange -> answer(exchange, 200, "{\"books\":{\"PUBLISHED\":" + (PUBLISHED_BY_ROUND_0 + ingested.size()) + "}}"));
        cluster.createContext("/index/status", exchange -> answer(exchange, 200, "{\"index_version\":\"" + INDEX_VERSION + "\"}"));
        cluster.createContext("/documents/", exchange -> {
            searches.add(exchange.getRequestHeaders().getFirst(ClusterRoles.TRACE_HEADER) + " " + exchange.getRequestURI().getRawPath());
            if (probesUntilTheSearcher.getAndDecrement() == 0) {
                serving.set(ROUND_1_SEARCHER);
            }
            exchange.getResponseHeaders().add(SearchHeaders.WORKER, serving.get());
            exchange.getResponseHeaders().add(SearchHeaders.INDEX_VERSION, INDEX_VERSION);
            answer(exchange, 200, "{}");
        });
        cluster.start();
        String url = "http://localhost:" + cluster.getAddress().getPort();
        environment = Map.of("TARANTINO_OPERATIONAL_URL", url, "TARANTINO_PUBLIC_URL", url, "TARANTINO_WORKLOAD", workload.toString(),
                "TARANTINO_PHASE_TIMEOUT_SECONDS", "5");
    }

    @AfterEach
    void stop() {
        cluster.stop(0);
    }

    @Test
    void clearsEveryRoleOfEveryAliveWorker() {
        assertEquals(RoleRotationTool.DONE, rotate("clear"));

        rolesActive.values().forEach(roles -> assertEquals(List.of(), roles));
    }

    @Test
    void runsARoundWithOneWorkerPerRoleItsHundredBooksAndItsHundredTracedSearches() {
        assertEquals(RoleRotationTool.DONE, rotate("1"));

        assertEquals(Map.of("n1-w1", List.of("indexer"), "n2-w1", List.of("query"), "n3-w1", List.of(), "n4-w1", List.of("crawler")),
                new TreeMap<>(rolesActive));
        assertEquals(IntStream.rangeClosed(1101, 1200).boxed().toList(), ingested);
        assertEquals(100, traced().size());
        assertEquals(List.of("1 /documents/love", "1 /documents/old+man+sea", "1 /documents/c%C3%A6sar", "1 /documents/love"),
                traced().subList(0, 4));
    }

    @Test
    void countsNoSearchUntilTheGatewayAnswersFromTheRoundsSearcherOnThePublishedIndex() {
        serving.set("n1-w1");
        probesUntilTheSearcher.set(2);

        assertEquals(RoleRotationTool.DONE, rotate("1"));

        assertEquals(List.of("null /documents/love", "null /documents/love", "null /documents/love"), searches.subList(0, 3));
        assertEquals(100, traced().size());
    }

    @Test
    void failsARoundWhoseSearcherTheGatewayNeverReaches() {
        serving.set("n1-w1");
        probesUntilTheSearcher.set(Integer.MAX_VALUE);

        assertEquals(RoleRotationTool.FAILED, rotate("1"));
        assertEquals(List.of(), traced());
    }

    @Test
    void failsARoundWhoseWorkersNeverReportTheirRoles() {
        cluster.removeContext("/control/workers");
        cluster.createContext("/control/workers", exchange -> {
            if (exchange.getRequestMethod().equals("PUT")) {
                answer(exchange, 200, "{}");
                return;
            }
            workers(exchange);
        });

        assertEquals(RoleRotationTool.FAILED, rotate("0"));
        assertEquals(List.of(), ingested);
    }

    @Test
    void refusesARoundOutsideTheFour() {
        assertEquals(RoleRotationTool.WRONG_USAGE, rotate("4"));
    }

    private List<String> traced() {
        return searches.stream().filter(search -> search.startsWith(TRACED)).toList();
    }

    private int rotate(String round) {
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        return RoleRotationTool.run(List.of(round), environment, clock, pause -> now.updateAndGet(instant -> instant.plus(pause)));
    }

    private void workers(HttpExchange exchange) throws IOException {
        if (exchange.getRequestMethod().equals("PUT")) {
            String workerId = exchange.getRequestURI().getPath().split("/")[3];
            JsonNode body = TarantinoJson.mapper().readTree(exchange.getRequestBody());
            rolesActive.put(workerId, StreamSupport.stream(body.path("roles").spliterator(), false).map(JsonNode::asText).toList());
            answer(exchange, 200, "{}");
            return;
        }
        String workers = rolesActive.entrySet().stream()
                .map(worker -> "{\"worker_id\":\"" + worker.getKey() + "\",\"node\":\"" + worker.getKey().substring(0, 2)
                        + "\",\"alive\":true,\"roles_active\":" + TarantinoJson.write(worker.getValue()) + "}")
                .collect(Collectors.joining(","));
        answer(exchange, 200, "{\"workers\":[" + workers + ",{\"worker_id\":\"n5-w1\",\"node\":\"n5\",\"alive\":false,\"roles_active\":[]}]}");
    }

    private static void answer(HttpExchange exchange, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream response = exchange.getResponseBody()) {
            response.write(bytes);
        }
    }
}
