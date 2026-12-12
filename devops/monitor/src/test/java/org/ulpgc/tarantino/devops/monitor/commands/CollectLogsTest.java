package org.ulpgc.tarantino.devops.monitor.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class CollectLogsTest {

    @TempDir
    Path run;

    @Test
    void writesEveryProcessOfEveryNodeAndTheGatewayCompressedUnderTheTrial() throws Exception {
        Map<String, List<String>> logs = Map.of("worker", List.of("2026-12-11T10:00:00Z started"), "gateway", List.of("GET /search 200"));

        int exit = new CollectLogs(fleet(logs)).collect(group(), run, Optional.of("trial-1"), silent());

        assertEquals(0, exit);
        assertEquals(List.of("2026-12-11T10:00:00Z started"), Files.readAllLines(run.resolve("logs/trial-1/n2/worker.log")));
        assertEquals("GET /search 200\n", gunzip(run.resolve("gateway/trial-1/n1.log.gz")));
        assertFalse(Files.exists(run.resolve("logs/trial-1/n1/worker2.log")));
    }

    private static NodeFleet fleet(Map<String, List<String>> logs) {
        return new NodeFleet() {
            @Override
            public String start(Member node, String groupId, OperationName operation, List<String> arguments) {
                return arguments.getFirst();
            }

            @Override
            public int await(Member node, String jobId, Consumer<String> lines) {
                logs.getOrDefault(jobId, List.of()).forEach(lines);
                return 0;
            }

            @Override
            public void stop(Member node, String jobId) {
                throw new AssertionError("Collecting stops no job");
            }
        };
    }

    private static Group group() {
        List<Member> members = List.of(member("n1", Seat.N1), member("n2", Seat.N2), member("n3", Seat.N3));
        return new Group("group-a", "A", 1, "operator", "local", members);
    }

    private static Member member(String hostname, Seat seat) {
        return new Member(hostname, hostname, "10.0.0." + (seat.ordinal() + 1), Instant.EPOCH, seat, SeatState.RUNNING, List.of());
    }

    private static String gunzip(Path file) throws IOException {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(file))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static OperationOutput silent() {
        return new OperationOutput() {
            @Override
            public void line(String text) {
            }

            @Override
            public void run(String runId) {
            }
        };
    }
}
