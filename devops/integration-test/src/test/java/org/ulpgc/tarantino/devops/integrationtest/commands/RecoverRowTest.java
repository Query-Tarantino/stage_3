package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.ContainerState;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoveryRow;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoverySettings;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.RecoveryTimings;
import org.ulpgc.tarantino.devops.integrationtest.ports.DevStack;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecoverRowTest {

    private static final RecoveryTimings QUICK = new RecoveryTimings(Duration.ofSeconds(2), Duration.ofMillis(1), Duration.ofSeconds(2),
            Duration.ofMillis(1), Duration.ofMillis(1), Duration.ofMillis(1));

    @TempDir
    Path root;

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private final List<String> runIds = new CopyOnWriteArrayList<>();

    @Test
    void armsOneWorkerOpensTheRunAtItsCrashBringsItBackAndEndsWithBenchRecovery() throws Exception {
        int exit = recover("07", "grid");

        assertEquals(0, exit);
        assertEquals(List.of("build bench", "seed", "fresh 1 {TARANTINO_CRASH_AT=indexer:during-batch-write}", "missing", "open recovery-07-grid-transactional-r3",
                "restart crashed", "missing", "bench recovery 07 run-1 2026-12-10T10:00:00Z", "logs", "close"), steps);
        assertEquals(List.of("run-1"), runIds);
        assertTrue(Files.readString(root.resolve("benchmarks/runs/run-1/log.txt")).contains("Opened run run-1 with failed_at 2026-12-10T10:00:00Z"));
    }

    @Test
    void killsTheControlLeaderAndRestartsItOnceAnotherOneLeads() throws Exception {
        int exit = recover("11", "local");

        assertEquals(0, exit);
        assertTrue(steps.indexOf("kill control-a") < steps.indexOf("start control-a"), steps.toString());
        assertTrue(steps.containsAll(List.of("seed", "bench wait QUEUED", "open recovery-11-local-transactional-r3")), steps.toString());
    }

    private int recover(String row, String design) throws InterruptedException {
        RecoverRow recovery = new RecoverRow(new ScriptedStack(), new RecordingRuns(), root, QUICK, Clock.systemUTC());
        return recovery.run(RecoveryRow.named(row).orElseThrow(), new RecoverySettings(design, "transactional"), new RunLog(new OperationOutput() {
            @Override
            public void line(String text) {
            }

            @Override
            public void run(String runId) {
                runIds.add(runId);
            }
        }));
    }

    private final class RecordingRuns implements RunRecords {
        @Override
        public String open(Path runs, String experiment, List<String> command, Map<String, String> variables) {
            steps.add("open " + experiment);
            return "run-1";
        }

        @Override
        public void close(Path runDirectory, Map<String, String> environment) {
            steps.add("close");
        }
    }

    private final class ScriptedStack implements DevStack {

        private int leaderReads;

        @Override
        public void seedFromMirror() {
            steps.add("seed");
        }

        @Override
        public void buildBench() {
            steps.add("build bench");
        }

        @Override
        public void freshStart(Map<String, String> variables, int workers, int controls) {
            steps.add("fresh " + workers + (variables.isEmpty() ? "" : " " + variables));
        }

        @Override
        public void startMissing(int workers, int controls) {
            steps.add("missing");
        }

        @Override
        public List<String> workers(boolean stoppedToo) {
            return stoppedToo ? List.of("crashed") : List.of("armed");
        }

        @Override
        public Optional<ContainerState> state(String container) {
            return Optional.of(container.equals("armed") ? new ContainerState("armed", "running", 0, "healthy", "")
                    : new ContainerState("crashed", "exited", 1, "", "2026-12-10T10:00:00Z"));
        }

        @Override
        public void docker(String verb, String container) {
            steps.add(verb + " " + container);
        }

        @Override
        public void service(String verb, String service) {
            steps.add(verb + " " + service);
        }

        @Override
        public String controlLeader() {
            return leaderReads++ < 2 ? "control-a" : "control-b";
        }

        @Override
        public int bench(List<String> arguments) {
            steps.add("bench " + String.join(" ", arguments));
            return 0;
        }

        @Override
        public void restartWithoutCrashPoint(String container, Path crashedLog) {
            steps.add("restart " + container);
        }

        @Override
        public void saveLogs(Path directory) {
            steps.add("logs");
        }
    }
}
