package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.model.campaign.CampaignSelection;
import org.ulpgc.tarantino.devops.integrationtest.ports.Checkout;
import org.ulpgc.tarantino.devops.integrationtest.ports.CourseClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CampaignTest {

    private static final String COMMIT = "3f2a9c1d00000000000000000000000000000000";
    private static final Map<String, String> CLEAN = Map.of("TARANTINO_REPETITIONS", "3", "TARANTINO_HOME", "/home/tarantino");

    @TempDir
    Path root;

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private final CollectedOutput output = new CollectedOutput();

    @Test
    void runsEveryStepOfTheBlockAndWritesItsRunsIntoRunsTxt() throws Exception {
        int exit = campaign(CLEAN, new RememberedSession("20261211-090000", "20261211-090000-lab-network-3f2a9c1")).run(selection("--only", "faults", "--design", "local"), List.of(), output);

        assertEquals(0, exit);
        List<String> runsTxt = Files.readAllLines(root.resolve("benchmarks/runs").resolve(ScriptedRuns.RUN_ID).resolve("runs.txt"));
        assertEquals("step\texit_code\truns", runsTxt.getFirst());
        assertEquals("integration-test.fault F1-one-node local --run 1\t0\t20261211-100000-F1-one-node-local-r1-3f2a9c1", runsTxt.get(1));
        assertEquals("fault-summary local this-commit\t0\t-", runsTxt.getLast());
        assertEquals(List.of("open campaign", "bench fault-summary", "close"), steps);
        assertEquals(1 + 5 + 1, runsTxt.size());
    }

    @Test
    void refusesWithoutRunningAnythingAndSaysWhyOnADryRunToo() throws Exception {
        Map<String, String> overriding = Map.of("TARANTINO_REPETITIONS", "3", "TARANTINO_INDEX_DESIGN", "grid");

        int exit = campaign(overriding, new RememberedSession()).run(selection("--dry-run", "--only", "behaviour"), List.of(), output);

        assertEquals(1, exit);
        assertTrue(output.lines.contains("integration-test.index-freshness local"), output.lines.toString());
        assertEquals(List.of("Not starting the campaign:", "  - the session of this operator machine was not started at 3f2a9c1",
                "  - the operator machine exports TARANTINO_INDEX_DESIGN; unset them", "  - block behaviour needs --course-client <path to load-test.jar>"),
                output.lines.subList(output.lines.size() - 4, output.lines.size()));
        assertTrue(steps.isEmpty(), steps.toString());
    }

    @Test
    void refusesARepetitionCountThatIsNotOfficial() throws Exception {
        assertEquals(2, campaign(Map.of("TARANTINO_REPETITIONS", "4"), new RememberedSession()).run(selection("--dry-run"), List.of(), output));
        assertEquals("TARANTINO_REPETITIONS must be one of 3 5 (SPEC 9), not 4", output.lines.getLast());
    }

    private Campaign campaign(Map<String, String> environment, RememberedSession session) {
        return new Campaign(name -> Optional.of(new FaultOperation(name)), new ScriptedTools(steps, Set.of(), root), new ScriptedRuns(steps), new SameCommit(),
                session, new ScriptedGroup(steps, 0), new NoImageMissing(), root, environment);
    }

    private static CampaignSelection selection(String... flags) {
        return CampaignSelection.parse(List.of(flags)).orElseThrow();
    }

    private final class FaultOperation implements Operation {

        private final String name;

        FaultOperation(String name) {
            this.name = name;
        }

        @Override
        public OperationName name() {
            return OperationName.parse(name);
        }

        @Override
        public String usage() {
            return name;
        }

        @Override
        public int run(List<String> arguments, OperationOutput output) {
            String runId = "20261211-100000-" + arguments.get(0) + "-" + arguments.get(1) + "-r" + arguments.get(3) + "-3f2a9c1";
            try {
                Files.createDirectories(root.resolve("benchmarks/runs").resolve(runId));
            } catch (IOException unwritable) {
                throw new UncheckedIOException(unwritable);
            }
            return 0;
        }
    }

    private static final class SameCommit implements Checkout {

        @Override
        public String commit() {
            return COMMIT;
        }

        @Override
        public List<String> refusals() {
            return List.of();
        }

        @Override
        public boolean sharesCode(String otherCommit) {
            return COMMIT.startsWith(otherCommit);
        }
    }

    private static final class NoImageMissing implements CourseClient {

        @Override
        public int run(Path jar, String publicUrl, Consumer<String> lines) {
            return 0;
        }

        @Override
        public Optional<String> missingImage() {
            return Optional.empty();
        }
    }
}
