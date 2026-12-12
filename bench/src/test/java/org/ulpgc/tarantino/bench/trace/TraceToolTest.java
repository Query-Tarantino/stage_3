package org.ulpgc.tarantino.bench.trace;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TraceToolTest {

    private static final Instant COMMAND = Instant.parse("2026-12-10T10:00:00Z");
    private static final String NEW_INSTANCE = "10.0.0.14:7000";

    @Test
    void writesTheEventsOfAJoinThatComeAfterTheScriptClosedIt(@TempDir Path runDirectory) throws IOException {
        writeRun(runDirectory);
        assertEquals(TraceTool.DONE, TraceTool.run(List.of("command", runDirectory.toString(), "join", "1", "true", "n4-w1", NEW_INSTANCE),
                Clock.fixed(COMMAND, ZoneOffset.UTC)));
        assertEquals(TraceTool.DONE, TraceTool.run(List.of("close", runDirectory.toString()), Clock.fixed(COMMAND.plusSeconds(1), ZoneOffset.UTC)));

        assertEquals(TraceTool.DONE, TraceTool.run(List.of(runDirectory.toString(), "local")));

        assertEquals(List.of(
                "case,repetition,instance,event,instant,seconds_since_command",
                "join,1,n4-w1,command,2026-12-10T10:00:00Z,0.000",
                "join,1,n4-w1,role_query_active,2026-12-10T10:00:02Z,2.000",
                "join,1,n4-w1,consul_passing,2026-12-10T10:00:03Z,3.000",
                "join,1,n4-w1,routing_added,2026-12-10T10:00:04Z,4.000",
                "join,1,n4-w1,first_routed_request,2026-12-10T10:00:05Z,5.000"),
                Files.readAllLines(runDirectory.resolve("trace.csv")));
        assertEquals(List.of(
                "instant,gateway,members",
                "2026-12-10T10:00:04Z,n1,10.0.0.11:7000;10.0.0.14:7000",
                "2026-12-10T10:00:06Z,n2,10.0.0.11:7000;10.0.0.14:7000"),
                Files.readAllLines(runDirectory.resolve("routing.csv")));
        List<String> summary = Files.readAllLines(runDirectory.resolve("summary.csv"));
        assertTrue(summary.contains("join_propagation,\"design=local\",4.00,0.00,0.00,4.00,4.00,4.00,s"), summary::toString);
        assertTrue(summary.contains("requests_failed,\"design=local,case=join\",0.00,0.00,0.00,0.00,0.00,0.00,requests"), summary::toString);
    }

    @Test
    void recordsWhenTheInstanceOfTheLastCaseAnswersReady(@TempDir Path runDirectory) throws IOException {
        AtomicInteger polls = new AtomicInteger();
        HttpServer instance = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        instance.createContext("/ready/query", exchange -> {
            exchange.sendResponseHeaders(polls.incrementAndGet() < 3 ? 503 : 200, -1);
            exchange.close();
        });
        instance.start();
        try {
            String endpoint = "127.0.0.1:" + instance.getAddress().getPort();
            TraceTool.run(List.of("command", runDirectory.toString(), "recover", "1", "true", "n3-w1", endpoint), Clock.systemUTC());

            assertEquals(TraceTool.DONE, TraceTool.run(List.of("await", runDirectory.toString(), "ready", "5"), Clock.systemUTC()));
        } finally {
            instance.stop(0);
        }

        TraceCaseInput recover = TraceCasesReader.read(runDirectory.resolve("trace-cases.json")).getFirst();
        assertEquals(3, polls.get());
        assertTrue(recover.readyOkAt().orElseThrow().isAfter(recover.commandAt()));
    }

    @Test
    void waitsUntilConsulNoLongerReportsTheInstancePassing(@TempDir Path runDirectory) throws IOException {
        assertEquals(3, consulPollsUntil(runDirectory, "critical", "passing", "critical"));
    }

    @Test
    void waitsUntilConsulReportsTheInstancePassing(@TempDir Path runDirectory) throws IOException {
        assertEquals(3, consulPollsUntil(runDirectory, "passing", "critical", "passing"));
    }

    private static int consulPollsUntil(Path runDirectory, String awaited, String before, String after) throws IOException {
        AtomicInteger polls = new AtomicInteger();
        HttpServer consul = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        consul.createContext("/v1/health/service/tarantino-query", exchange -> {
            byte[] body = consulAnswer(polls.incrementAndGet() < 3 ? before : after).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        consul.start();
        try {
            TraceTool.run(List.of("command", runDirectory.toString(), "role_move", "1", "true", "n2-w1", "10.0.0.12:7000"), Clock.systemUTC());

            assertEquals(TraceTool.DONE, TraceTool.run(List.of("await", runDirectory.toString(), awaited, "5"), Clock.systemUTC(),
                    Map.of("TARANTINO_CONSUL", "http://127.0.0.1:" + consul.getAddress().getPort())));
        } finally {
            consul.stop(0);
        }
        return polls.get();
    }

    @Test
    void refusesAnUnknownCaseOrAMissingArgument(@TempDir Path runDirectory) {
        String run = runDirectory.toString();

        assertEquals(TraceTool.WRONG_USAGE, TraceTool.run(List.of("command", run, "crash", "1", "true", "n4-w1", NEW_INSTANCE), Clock.systemUTC()));
        assertEquals(TraceTool.WRONG_USAGE, TraceTool.run(List.of("command", run, "join", "0", "true", "n4-w1", NEW_INSTANCE), Clock.systemUTC()));
        assertEquals(TraceTool.WRONG_USAGE, TraceTool.run(List.of("await", run, "ready"), Clock.systemUTC()));
        assertEquals(TraceTool.FAILED, TraceTool.run(List.of("close", run), Clock.systemUTC()));
        assertEquals(TraceTool.WRONG_USAGE, TraceTool.run(List.of(run, "mongo"), Clock.systemUTC()));
    }

    private static String consulAnswer(String status) {
        return """
                [{"Node": {"Node": "n2"},
                  "Service": {"ID": "n2-w1-query", "Address": "10.0.0.12", "Port": 7000, "Meta": {"worker_id": "n2-w1"}},
                  "Checks": [{"CheckID": "service:n2-w1-query", "ServiceID": "n2-w1-query", "Status": "%s"}]}]
                """.formatted(status);
    }

    private static void writeRun(Path runDirectory) throws IOException {
        Files.writeString(runDirectory.resolve("manifest.json"), """
                {
                  "run_id": "20261210-095900-routing-trace-local-abc1234",
                  "nodes": [
                    %s,
                    %s
                  ]
                }
                """.formatted(node("n1", "10.0.0.11"), node("n4", "10.0.0.14")));
        write(runDirectory.resolve("logs/n4/worker.log"),
                "worker-1  | 2026-12-10T10:00:02Z INFO role name=query from=STARTING to=ACTIVE assignment=1 at=2026-12-10T10:00:02Z worker=n4-w1 node=n4\n");
        writeGzip(runDirectory.resolve("gateway/n1.log.gz"),
                "routing upstream=query_ready members=10.0.0.11:7000,10.0.0.14:7000 at=2026-12-10T10:00:04Z gateway=unknown\n");
        writeGzip(runDirectory.resolve("gateway/n2.log.gz"),
                "routing upstream=query_ready members=10.0.0.11:7000,10.0.0.14:7000 at=2026-12-10T10:00:06Z gateway=unknown\n");
        writeGzip(runDirectory.resolve("load/fault-load.csv.gz"), """
                instant,path,status,latency_us,request_id,worker,node,index_version,computed_by,error_kind
                2026-12-10T10:00:05Z,/documents/love,200,9000,request-1,n4-w1,n4,g1-b1,local,none
                """);
        write(runDirectory.resolve("health.csv"), """
                instant,worker_id,state,error_kind
                2026-12-10T10:00:03Z,n4-w1,passing,
                """);
    }

    private static String node(String name, String address) {
        return """
                {
                  "name": "%s",
                  "address": "%s",
                  "clock_offset_at_start": { "offset_ms": 0.0, "round_trip_ms": 0.5 },
                  "processes": {
                    "worker": { "replicas": 1, "tarantino_variables": {
                      "TARANTINO_WORKER_ID": "%s-w1", "TARANTINO_PORT": "7000", "TARANTINO_INDEX_DESIGN": "local" } }
                  }
                }""".formatted(name, address, name);
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static void writeGzip(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        try (Writer writer = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(file)), StandardCharsets.UTF_8)) {
            writer.write(content);
        }
    }
}
