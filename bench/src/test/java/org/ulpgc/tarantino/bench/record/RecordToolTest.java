package org.ulpgc.tarantino.bench.record;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordToolTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-09T10:00:00Z"), ZoneOffset.UTC);
    private static final String CONTAINER_SAMPLE = """
            {"CPUPerc":"112.47%","MemUsage":"512.5MiB / 7.47GiB","Name":"tarantino-worker-1"}""";
    private static final String HOST_READINGS = """
            2
            cpu  100 0 0 100 0 0 0 0 0 0
            MemTotal: 4000 kB
            MemAvailable: 1000 kB
            eno1: 10 0 0 0 0 0 0 0 20 0 0 0 0 0 0 0
            end-of-reading
            cpu  150 0 0 150 0 0 0 0 0 0
            end-of-reading
            """;

    @TempDir
    Path directory;

    @Test
    void recordsTheContainersAndTheHostOfEveryNodeOverItsOwnStreams() throws IOException {
        Path inventory = Files.writeString(directory.resolve("inventory.env"), """
                TARANTINO_NODES=n1,n2
                TARANTINO_ADDRESS_n1=10.0.0.1
                TARANTINO_ADDRESS_n2=10.0.0.2
                TARANTINO_INTERFACE_n1=eno1
                TARANTINO_INTERFACE_n2=eno1
                """);
        Map<String, List<String>> opened = new ConcurrentHashMap<>();

        int exitCode = RecordTool.run(List.of(directory.resolve("run").toString()), inventory, Map.of(), command -> stream(command, opened), CLOCK);

        assertEquals(0, exitCode);
        assertEquals(4, opened.size());
        assertTrue(opened.keySet().stream().allMatch(remote -> remote.startsWith("10.0.0.")), opened.toString());
        for (String node : List.of("n1", "n2")) {
            Path nodeDirectory = directory.resolve("run/nodes").resolve(node);
            assertEquals(List.of("instant,container,cpu_percent,memory_bytes", "2026-12-09T10:00:00Z,tarantino-worker-1,112.47,537395200"),
                    Files.readAllLines(nodeDirectory.resolve("stats.csv")));
            assertEquals(List.of(NodeHostSample.CSV_HEADER, "2026-12-09T10:00:00Z,100.00,3072000,10,20"),
                    Files.readAllLines(nodeDirectory.resolve("host.csv")));
        }
    }

    private static BufferedReader stream(List<String> command, Map<String, List<String>> opened) {
        String remoteCommand = command.getLast();
        opened.put(command.get(command.size() - 2) + " " + remoteCommand, command);
        return new BufferedReader(new StringReader(remoteCommand.startsWith("docker stats") ? CONTAINER_SAMPLE : HOST_READINGS));
    }
}
