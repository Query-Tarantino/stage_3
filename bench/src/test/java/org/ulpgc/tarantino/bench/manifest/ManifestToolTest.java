package org.ulpgc.tarantino.bench.manifest;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ManifestToolTest {

    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");
    private static final String DOCKER_INFO = """
            {"ServerVersion":"28.3.2","OperatingSystem":"Docker Desktop","NCPU":8,"MemTotal":8222093312}
            """;
    private static final String CONTROL_REPLICA = """
            {"Config": {"Labels": {"com.docker.compose.service": "control"},
                        "Env": ["TARANTINO_RECONCILE_SECONDS=3", "JAVA_VERSION=jdk-25.0.1+8", "JAVA_TOOL_OPTIONS=-Xmx512m"]}}""";

    @TempDir
    Path runsDirectory;

    private final ByteArrayOutputStream printed = new ByteArrayOutputStream();

    @Test
    void startsARunNamedAfterTheExperimentAndCommitAndFinishesIt() throws IOException {
        int started = ManifestTool.run(List.of("start", runsDirectory.toString(), "recovery-04-r2", "0",
                "--", "scripts/recovery/04-indexer-after-claim.sh", "2"), stack(), new PrintStream(printed, true, StandardCharsets.UTF_8), Optional.empty(), Map.of());

        String runId = printed.toString(StandardCharsets.UTF_8).strip();
        Path runDirectory = runsDirectory.resolve(runId);
        Manifest manifest = Manifest.readFrom(runDirectory);
        assertEquals(ManifestTool.DONE, started);
        assertTrue(runId.matches("\\d{8}-\\d{6}-recovery-04-r2-3f2a9c1"), runId);
        assertEquals(new GitState("3f2a9c1", true, "arch-testing"), manifest.git());
        assertEquals(List.of("scripts/recovery/04-indexer-after-claim.sh", "2"), manifest.command());
        assertEquals(new DockerState("28.3.2", "Docker Desktop", 8, 8_222_093_312L, false), manifest.docker());
        assertEquals(Map.of("control", new ServiceConfiguration(1, "jdk-25.0.1+8", "-Xmx512m",
                Map.of("TARANTINO_RECONCILE_SECONDS", "3"))), manifest.services());
        assertNull(manifest.end());

        assertEquals(ManifestTool.DONE, ManifestTool.run(List.of("finish", runDirectory.toString()), stack(), System.out, Optional.empty(), Map.of()));

        Manifest finished = Manifest.readFrom(runDirectory);
        assertFalse(finished.end().isBefore(finished.start()));
        assertEquals(manifest.withEnd(finished.end()), finished);
    }

    @Test
    void recordsTheTarantinoVariablesOfTheScriptThatOpenedTheRun() {
        ManifestTool.run(List.of("start", runsDirectory.toString(), "design-comparison", "0", "--", "run.sh"), stack(),
                new PrintStream(printed, true, StandardCharsets.UTF_8), Optional.empty(),
                Map.of("TARANTINO_MEASUREMENT_SECONDS", "120", "TARANTINO_REPETITIONS", "3", "HOME", "/home/operator"));

        Manifest manifest = Manifest.readFrom(runsDirectory.resolve(printed.toString(StandardCharsets.UTF_8).strip()));

        assertEquals(Map.of("TARANTINO_MEASUREMENT_SECONDS", "120", "TARANTINO_REPETITIONS", "3"), manifest.tarantinoVariables());
    }

    @Test
    void writesSnakeCaseJsonWithUtcDates() throws IOException {
        ManifestTool.run(List.of("start", runsDirectory.toString(), "coordination-cost", "4", "--", "run.sh"), stack(),
                new PrintStream(printed, true, StandardCharsets.UTF_8), Optional.empty(), Map.of());

        Path written = runsDirectory.resolve(printed.toString(StandardCharsets.UTF_8).strip()).resolve(Manifest.FILE_NAME);
        JsonNode manifest = TarantinoJson.mapper().readTree(Files.readString(written));
        assertEquals(4, manifest.get("client_concurrency").asInt());
        assertTrue(manifest.get("start").asText().endsWith("Z"));
        assertTrue(manifest.get("host").has("free_disk_bytes"));
        assertEquals("-Xmx512m", manifest.get("services").get("control").get("java_tool_options").asText());
    }

    @Test
    void recordsEachTrialWithTheReplicasRunningWhenItStarts() {
        ManifestTool.run(List.of("start", runsDirectory.toString(), "coordination-cost", "0", "--", "run.sh"), stack(),
                new PrintStream(printed, true, StandardCharsets.UTF_8), Optional.empty(), Map.of());
        String runDirectory = runsDirectory.resolve(printed.toString(StandardCharsets.UTF_8).strip()).toString();

        assertEquals(ManifestTool.DONE, ManifestTool.run(List.of("trial", runDirectory, "replicas-1-rep-1"), stack(), System.out, Optional.empty(), Map.of()));
        assertEquals(ManifestTool.DONE, ManifestTool.run(List.of("trial", runDirectory, "replicas-2-rep-1"), stack("c1\nc2\n"), System.out, Optional.empty(), Map.of()));

        List<Trial> trials = Manifest.readFrom(Path.of(runDirectory)).trials();
        assertEquals(List.of("replicas-1-rep-1", "replicas-2-rep-1"), trials.stream().map(Trial::name).toList());
        assertEquals(List.of(1, 2), trials.stream().map(trial -> trial.services().get("control").replicas()).toList());
    }

    @Test
    void recordsTheSessionAndEveryNodeOfALabRunInsteadOfThisMachinesStack() throws IOException {
        Lab lab = lab(new ClusterApi() {
            @Override
            public List<JsonNode> workers() {
                return List.of(worker("n1-w1", "n1", "10.0.0.11", true), worker("n2-w1", "n2", "10.0.0.12", false));
            }

            @Override
            public Instant now(String host, int port) {
                return host.equals("10.0.0.11") && port == 7000 ? NOW.plusMillis(250) : NOW;
            }
        });

        Path runDirectory = startAndFinishWithOneTrial(lab);

        Manifest manifest = Manifest.readFrom(runDirectory);
        assertEquals("20261209-081812-lab-network-3f2a9c1", manifest.session().labNetworkRunId());
        assertEquals("eno1", manifest.session().inventory().get("TARANTINO_INTERFACE_n1"));
        assertNull(manifest.session().deployment());
        assertNull(manifest.docker());
        assertEquals(Map.of(), manifest.services());
        assertEquals(List.of("n1", "n2"), manifest.nodes().stream().map(NodeManifest::name).toList());
        NodeManifest n1 = manifest.nodes().getFirst();
        NodeManifest n2 = manifest.nodes().get(1);
        assertEquals("10.0.0.12", n2.address());
        assertEquals(12, n2.host().cores());
        assertTrue(n2.docker().rootless());
        assertEquals("-Xmx4g", n2.processes().get("worker").javaToolOptions());
        assertEquals(List.of("n1-w1"), n1.workers().stream().map(worker -> worker.path("worker_id").asText()).toList());
        assertEquals(new ClockOffset(250.0, 0.0), n1.clockOffsetAtStart());
        assertEquals(new ClockOffset(250.0, 0.0), n1.clockOffsetAtEnd());
        assertNull(n2.clockOffsetAtStart());
        assertEquals(1000, n1.linkSpeedMbps());
        assertNull(n2.linkSpeedMbps());
        assertEquals(List.of("n1", "n2"), List.copyOf(manifest.trials().getFirst().nodes().keySet()));
    }

    @Test
    void recordsWhatWasDeployedWhenTheRunStarted() throws IOException {
        Lab lab = lab(new ClusterApi() {
            @Override
            public List<JsonNode> workers() {
                return List.of();
            }

            @Override
            public Instant now(String host, int port) {
                return NOW;
            }
        });
        Files.writeString(runsDirectory.resolve("deployment.env"), """
                DESIGN=grid
                CONFIGURATION=W4
                TARANTINO_GRID_BACKUPS=0
                """);

        Manifest manifest = Manifest.readFrom(startAndFinishWithOneTrial(lab));

        assertEquals(Map.of("DESIGN", "grid", "CONFIGURATION", "W4", "TARANTINO_GRID_BACKUPS", "0"), manifest.session().deployment());
    }

    @Test
    void readsANodesClockFromItsNextAliveWorkerWhenOneIsAlreadyGone() throws IOException {
        Lab lab = lab(new ClusterApi() {
            @Override
            public List<JsonNode> workers() {
                return List.of(worker("n1-w1", "n1", "10.0.0.11", true), worker("n1-w2", "n1", "10.0.0.21", true),
                        worker("n2-w1", "n2", "10.0.0.12", true));
            }

            @Override
            public Instant now(String host, int port) {
                if (host.equals("10.0.0.21")) {
                    return NOW.plusMillis(250);
                }
                throw new UncheckedIOException(new ConnectException("Connection refused"));
            }
        });

        Manifest manifest = Manifest.readFrom(startAndFinishWithOneTrial(lab));

        assertEquals(new ClockOffset(250.0, 0.0), manifest.nodes().getFirst().clockOffsetAtStart());
        assertNull(manifest.nodes().get(1).clockOffsetAtEnd());
        assertNotNull(manifest.end());
    }

    @Test
    void recordsTheNodesOfALabRunOpenedBeforeTheClusterAnswers() throws IOException {
        Lab lab = lab(new ClusterApi() {
            @Override
            public List<JsonNode> workers() {
                throw new UncheckedIOException(new ConnectException("Connection refused"));
            }

            @Override
            public Instant now(String host, int port) {
                throw new UncheckedIOException(new ConnectException("Connection refused"));
            }
        });

        Manifest manifest = Manifest.readFrom(startAndFinishWithOneTrial(lab));

        assertEquals(2, manifest.nodes().size());
        assertTrue(manifest.nodes().stream().allMatch(node -> node.workers().isEmpty() && node.clockOffsetAtEnd() == null));
        assertNotNull(manifest.end());
    }

    @Test
    void opensTheLabNetworkRunBeforeTheSessionKnowsItsId() throws IOException {
        Lab lab = labWithoutLabNetworkRun();

        ManifestTool.run(List.of("start", runsDirectory.toString(), "lab-network", "0", "--", "cluster/session.sh"), lab(),
                new PrintStream(printed, true, StandardCharsets.UTF_8), Optional.of(lab), Map.of());

        String runId = printed.toString(StandardCharsets.UTF_8).strip();
        assertEquals(runId, Manifest.readFrom(runsDirectory.resolve(runId)).session().labNetworkRunId());
    }

    @Test
    void refusesAnyOtherLabRunBeforeTheLabNetworkRun() throws IOException {
        Lab lab = labWithoutLabNetworkRun();

        assertThrows(IllegalStateException.class, () -> ManifestTool.run(
                List.of("start", runsDirectory.toString(), "index-freshness-local", "0", "--", "run.sh"), lab(),
                new PrintStream(printed, true, StandardCharsets.UTF_8), Optional.of(lab), Map.of()));
    }

    private Lab labWithoutLabNetworkRun() throws IOException {
        Lab lab = lab(new ClusterApi() {
            @Override
            public List<JsonNode> workers() {
                return List.of();
            }

            @Override
            public Instant now(String host, int port) {
                return NOW;
            }
        });
        Files.writeString(runsDirectory.resolve("session.env"), "SESSION_ID=20261209-081500" + System.lineSeparator());
        return lab;
    }

    private Lab lab(ClusterApi cluster) throws IOException {
        return new Lab(Files.writeString(runsDirectory.resolve("inventory.env"), """
                TARANTINO_NODES="n1 n2"
                TARANTINO_ADDRESS_n1=10.0.0.11
                TARANTINO_ADDRESS_n2=10.0.0.12
                TARANTINO_INTERFACE_n1=eno1
                """), Files.writeString(runsDirectory.resolve("session.env"), """
                SESSION_ID=20261209-081500
                LAB_NETWORK_RUN_ID=20261209-081812-lab-network-3f2a9c1
                """), cluster, Clock.fixed(NOW, ZoneOffset.UTC), Map.of());
    }

    private Path startAndFinishWithOneTrial(Lab lab) {
        ManifestTool.run(List.of("start", runsDirectory.toString(), "index-freshness-local", "0", "--", "run.sh"), lab(),
                new PrintStream(printed, true, StandardCharsets.UTF_8), Optional.of(lab), Map.of());
        Path runDirectory = runsDirectory.resolve(printed.toString(StandardCharsets.UTF_8).strip());
        ManifestTool.run(List.of("trial", runDirectory.toString(), "design-local-rep-1"), lab(), System.out, Optional.of(lab), Map.of());
        ManifestTool.run(List.of("finish", runDirectory.toString()), lab(), System.out, Optional.of(lab), Map.of());
        return runDirectory;
    }

    private static JsonNode worker(String workerId, String node, String host, boolean alive) {
        return TarantinoJson.mapper().createObjectNode().put("worker_id", workerId).put("node", node).put("host", host)
                .put("port", 7000).put("alive", alive);
    }

    @Test
    void answersWrongUsageWithoutTheCommandOrTheConcurrency() {
        assertEquals(ManifestTool.WRONG_USAGE, ManifestTool.run(List.of("start", runsDirectory.toString(), "x", "0"), stack(), System.out, Optional.empty(), Map.of()));
        assertEquals(ManifestTool.WRONG_USAGE, ManifestTool.run(List.of("start", runsDirectory.toString(), "x", "many", "--", "run.sh"), stack(), System.out, Optional.empty(), Map.of()));
        assertEquals(ManifestTool.WRONG_USAGE, ManifestTool.run(List.of("finish"), stack(), System.out, Optional.empty(), Map.of()));
    }

    @Test
    void answersWrongUsageForATrialNotNamedAfterItsFactorsAndRepetition() {
        String runDirectory = runsDirectory.toString();
        assertEquals(ManifestTool.WRONG_USAGE, ManifestTool.run(List.of("trial", runDirectory, "replicas-2"), stack(), System.out, Optional.empty(), Map.of()));
        assertEquals(ManifestTool.WRONG_USAGE, ManifestTool.run(List.of("trial", runDirectory, "../replicas-2-rep-1"), stack(), System.out, Optional.empty(), Map.of()));
        assertEquals(ManifestTool.WRONG_USAGE, ManifestTool.run(List.of("trial", runDirectory), stack(), System.out, Optional.empty(), Map.of()));
    }

    private static CommandRunner stack() {
        return stack("c1\n");
    }

    private static CommandRunner lab() {
        CommandRunner operator = stack();
        Map<String, String> nodeOutputs = Map.of(
                "nproc", " Intel(R) Core(TM) i7-8700 CPU @ 3.20GHz\n12\n16084984\n502468108288 401227632640\nUbuntu 24.04.2 LTS\n",
                "'docker' 'info'", "{\"ServerVersion\":\"28.3.2\",\"SecurityOptions\":[\"name=rootless\"]}",
                "'docker' 'ps'", "w1\n",
                "'cat' '/sys/class/net/eno1/speed'", "1000\n",
                "'docker' 'inspect' 'w1'", """
                        [{"Config": {"Labels": {"com.docker.compose.service": "worker"}, "Env": ["JAVA_TOOL_OPTIONS=-Xmx4g"]}}]""");
        return command -> command.getFirst().equals("ssh")
                ? nodeOutputs.entrySet().stream().filter(output -> command.getLast().contains(output.getKey()))
                        .map(Map.Entry::getValue).findFirst().orElseThrow()
                : operator.output(command);
    }

    private static CommandRunner stack(String controlContainerIds) {
        ProcessCommandRunner host = new ProcessCommandRunner();
        List<String> inspect = Stream.concat(ServiceConfiguration.INSPECT.stream(), controlContainerIds.lines()).toList();
        String controlContainers = controlContainerIds.lines().map(id -> CONTROL_REPLICA).collect(Collectors.joining(",", "[", "]"));
        Map<List<String>, String> outputs = Map.of(
                GitState.SHORT_COMMIT, "3f2a9c1\n",
                GitState.CHANGED_FILES, "",
                GitState.BRANCH, "arch-testing\n",
                DockerState.INFO, DOCKER_INFO,
                ServiceConfiguration.CONTAINER_IDS, controlContainerIds,
                inspect, controlContainers);
        return command -> outputs.containsKey(command) ? outputs.get(command) : host.output(command);
    }
}
