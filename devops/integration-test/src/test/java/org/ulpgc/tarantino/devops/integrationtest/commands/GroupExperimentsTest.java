package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.integrationtest.ports.CourseClient;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroupExperimentsTest {

    private static final String EMPTY_FILE_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path root;

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private final CollectedOutput output = new CollectedOutput();

    @BeforeEach
    void workload() throws IOException {
        Files.createDirectories(root.resolve("workload"));
        Files.write(root.resolve("workload/tranche1_ids.txt"), List.of("1342", "84", "11"));
        Files.write(root.resolve(WorkloadFiles.CORPUS_SHA), List.of("aa  1342.txt", "bb  84.txt"));
    }

    @Test
    void indexFreshnessWaitsForTrancheOneThenTimesTheBooksAgainstTheGatewayOfN1() throws Exception {
        int exit = runner().run(new IndexFreshness(tools(Set.of()), root), "grid", List.of(), output);

        assertEquals(0, exit);
        assertEquals(List.of("teardown", "deploy grid W4 {TARANTINO_CANDIDATES=tranche1_ids.txt}", "open index-freshness-grid",
                "bench wait PUBLISHED 3 1800", "bench freshness " + ScriptedGroup.OPERATIONAL_URL, "collect", "close"), steps);
    }

    @Test
    void roleRotationClearsTheRolesRunsFourRoundsAndBuildsTheMatrixFromTheCollectedLogs() throws Exception {
        int exit = runner().run(new RoleRotation(tools(Set.of()), CLOCK), "local", List.of(), output);

        assertEquals(0, exit);
        assertEquals(List.of("bench role-rotation clear", "bench role-rotation 0", "bench role-rotation 1", "bench role-rotation 2",
                "bench role-rotation 3", "collect", "bench matrix", "close"), steps.subList(3, steps.size()));
        assertTrue(output.lines.contains("Round 1: n4-w1 gets [crawler]"), output.lines.toString());
    }

    @Test
    void roleRotationStopsAtTheFirstFailedRoundButStillCollects() throws Exception {
        int exit = runner().run(new RoleRotation(tools(Set.of("1")), CLOCK), "grid", List.of(), output);

        assertEquals(1, exit);
        assertTrue(steps.containsAll(List.of("bench role-rotation 1", "collect", "close")) && !steps.contains("bench role-rotation 2"), steps.toString());
        assertTrue(output.lines.contains("role-rotation: round 1 failed"), output.lines.toString());
    }

    @Test
    void courseClientRefusesAJarThatIsNotTheCoursesOwn() throws IOException {
        Path jar = Files.writeString(root.resolve("load-test.jar"), "not the course client");

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new CourseClientLoad(jar, new MinuteLines(), new ScriptedGroup(steps, 0), tools(Set.of()), root));

        assertTrue(refused.getMessage().endsWith("is not the course client built from the professors' JDK9+ source (SHA-256 " + CourseClientLoad.CLIENT_JAR_SHA256 + ")"));
    }

    @Test
    void courseClientRunsTheClientAgainstN1KeepsItsOutputAndChecksTheDocumentsAfterCollecting() throws Exception {
        int exit = runner().run(new CourseClientLoad(courseJar(), EMPTY_FILE_SHA256, new MinuteLines(), new ScriptedGroup(steps, 0), tools(Set.of()), root), "local", List.of(), output);

        assertEquals(0, exit);
        assertEquals(List.of("bench wait PUBLISHED 2 1800", "bench ready " + ScriptedGroup.OPERATIONAL_URL + " 1800", "client http://n1:80", "collect",
                "checks documents", "close"), steps.subList(3, steps.size()));
        assertEquals(List.of("minute 1: 120 requests"), Files.readAllLines(root.resolve("benchmarks/runs").resolve(ScriptedRuns.RUN_ID).resolve("course-client.log")));
    }

    private Path courseJar() throws IOException {
        Path jar = root.resolve("load-test.jar");
        Files.writeString(jar, "");
        return jar;
    }

    private ScriptedTools tools(Set<String> failing) {
        return new ScriptedTools(steps, failing, root);
    }

    private SingleDeployment runner() {
        return new SingleDeployment(new ScriptedGroup(steps, 0), new ScriptedRuns(steps), root);
    }

    private final class MinuteLines implements CourseClient {

        @Override
        public int run(Path jar, String publicUrl, Consumer<String> lines) {
            steps.add("client " + publicUrl);
            lines.accept("minute 1: 120 requests");
            return 0;
        }

        @Override
        public Optional<String> missingImage() {
            return Optional.empty();
        }
    }
}
