package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.deployment.model.Requirements;
import org.ulpgc.tarantino.devops.integrationtest.adapters.GroupLabNodes;
import org.ulpgc.tarantino.devops.integrationtest.ports.LabSession;
import org.ulpgc.tarantino.devops.integrationtest.ports.SessionRuns;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

class LabSessionsTest {

    private static final Requirements THREE_GIB_HEAPS = Requirements.forWorkerHeap(3 * Requirements.GIB, 7071);
    private static final long SIXTEEN_GIB = 16 * Requirements.GIB;

    @TempDir
    Path root;

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private final ScriptedGroup group = new ScriptedGroup(steps, 0);
    private final RememberedSession session = new RememberedSession();
    private final CollectedOutput output = new CollectedOutput();

    @Test
    void checksTheNodesWritesTheInventoryAndMeasuresTheNetworkAsTheFirstRun() {
        group.nodeSeats = 4;
        List.of("n1", "n2", "n3", "n4").forEach(seat -> facts(seat, "i5-12500", 12, SIXTEEN_GIB));

        assertEquals(0, sessions().start(List.of("integration-test.session-start"), output));

        assertEquals(Optional.of("20261211-083000"), session.sessionId());
        assertEquals(Optional.of(ScriptedRuns.RUN_ID), session.labNetworkRunId());
        assertEquals(new LabSession.InventoryNode("n3", "10.0.0.3", "eth0"), session.nodes.get(2));
        assertEquals(List.of("open lab-network", "bench network"), steps.subList(4, 6));
        assertEquals("Session 20261211-083000 is ready on n1 n2 n3 n4", output.lines.getLast());
    }

    @Test
    void refusesNodesThatDifferFromN1OrLackRamAndWritesNothing() {
        group.nodeSeats = 4;
        facts("n1", "i5-12500", 12, SIXTEEN_GIB);
        facts("n2", "i5-12500", 12, SIXTEEN_GIB);
        facts("n3", "i7-12700", 12, SIXTEEN_GIB);
        facts("n4", "i5-12500", 12, 8 * Requirements.GIB);

        assertEquals(1, sessions().start(List.of(), output));

        assertEquals(List.of("  - n3 has another CPU than n1: i7-12700", "  - n4 has 8 GiB of RAM and n1 16",
                "  - n4 has 8 GiB of RAM, below 4 times TARANTINO_WORKER_HEAP"), output.lines.subList(1, output.lines.size()));
        assertTrue(session.sessionId().isEmpty());
    }

    @Test
    void refusesAGroupWithoutN1ToN4() {
        group.nodeSeats = 3;

        assertEquals(1, sessions().start(List.of(), output));
        assertEquals("A session needs computers in seats n1 to n4; the group has n1 n2 n3", output.lines.getLast());
    }

    @Test
    void endsWithTheTeardownTheArchiveAndTheBranchThenForgetsTheSession() throws InterruptedException {
        session.begin("20261211-083000", false, List.of());

        assertEquals(0, sessions().end("Ana Pérez", "ana@example.org", output));

        assertEquals(List.of("teardown", "archive 20261211-083000", "branch 20261211-083000 Ana Pérez ana@example.org"), steps);
        assertTrue(session.sessionId().isEmpty());
        assertEquals(1, sessions().end("Ana Pérez", "ana@example.org", output));
    }

    private LabSessions sessions() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-11T08:30:00Z"), ZoneOffset.UTC);
        return new LabSessions(group, new GroupLabNodes(group), new ScriptedTools(steps, Set.of(), root), new ScriptedRuns(steps), session,
                new RecordedRuns(), THREE_GIB_HEAPS, root, clock);
    }

    private void facts(String seat, String cpu, int cores, long memoryBytes) {
        group.printed.put("deployment.node-facts " + seat, List.of("""
                {"cpu": "%s", "cores": %d, "memory_bytes": %d, "free_disk_bytes": %d, "docker_info": {}, "interface": "eth0"}"""
                .formatted(cpu, cores, memoryBytes, 100 * Requirements.GIB)));
    }

    private final class RecordedRuns implements SessionRuns {

        @Override
        public Path archive(String sessionId) {
            steps.add("archive " + sessionId);
            return root.resolve("runs-" + sessionId + ".zip");
        }

        @Override
        public Optional<String> branch(String sessionId, String name, String email, Consumer<String> lines) {
            steps.add("branch " + sessionId + " " + name + " " + email);
            return Optional.of("runs/" + sessionId);
        }
    }
}
