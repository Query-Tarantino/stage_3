package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;
import org.ulpgc.tarantino.devops.integrationtest.ports.Recording;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FleetRecordingTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC);
    private static final List<String> HOST_LINES = List.of("source docker-vm", "4",
            "cpu  100 0 100 800 0 0 0 0 0 0", "MemTotal: 8000 kB", "MemAvailable: 6000 kB", "  eth0: 1000 1 0 0 0 0 0 0 2000 2", "end-of-reading",
            "cpu  150 0 150 900 0 0 0 0 0 0", "MemTotal: 8000 kB", "MemAvailable: 5000 kB", "  eth0: 3000 3 0 0 0 0 0 0 5000 5", "end-of-reading");
    private static final String STATS_LINE = "{\"Name\":\"tarantino-worker-1\",\"CPUPerc\":\"12.50%\",\"MemUsage\":\"512MiB / 2GiB\"}";

    @TempDir
    Path run;

    private final List<String> started = new CopyOnWriteArrayList<>();
    private final List<String> stopped = new CopyOnWriteArrayList<>();
    private final Map<String, CountDownLatch> running = new ConcurrentHashMap<>();

    @Test
    void writesEveryNodesStatsAndHostSamplesUntilStoppedLikeBenchRecord() throws Exception {
        Recording recording = FleetRecording.start(new SampleFleet(), group(), run, CLOCK);

        int failed = recording.stop();

        assertEquals(0, failed);
        assertEquals(List.of("n1 [containers]", "n1 [host]", "n2 [containers]", "n2 [host]"), started);
        assertEquals(4, stopped.size());
        List<String> host = Files.readAllLines(run.resolve("nodes/n2/host.csv"));
        assertEquals("instant,cpu_percent,memory_used_bytes,received_bytes,sent_bytes,source", host.getFirst());
        assertEquals(List.of("2026-12-11T10:00:00Z,200.00,3072000,3000,5000,docker-vm"), host.subList(1, host.size()));
        assertEquals(2, Files.readAllLines(run.resolve("nodes/n1/stats.csv")).size());
    }

    private static Group group() {
        return new Group("group-a", "A", 1, "operator", "grid", List.of(node("n1", Seat.N1), node("n2", Seat.N2)));
    }

    private static Member node(String hostname, Seat seat) {
        return new Member(hostname, hostname, "10.0.0." + (seat.ordinal() + 1), Instant.EPOCH, seat, SeatState.RUNNING, List.of());
    }

    private final class SampleFleet implements NodeFleet {

        @Override
        public String start(Member node, String groupId, OperationName operation, List<String> arguments) {
            started.add(node.seat().id() + " " + arguments);
            String jobId = node.seat().id() + "-" + arguments.getFirst();
            running.put(jobId, new CountDownLatch(1));
            return jobId;
        }

        @Override
        public int await(Member node, String jobId, Consumer<String> lines) throws InterruptedException {
            (jobId.endsWith("host") ? HOST_LINES : List.of(STATS_LINE)).forEach(lines);
            running.get(jobId).await();
            return Job.INTERRUPTED;
        }

        @Override
        public void stop(Member node, String jobId) {
            stopped.add(jobId);
            running.get(jobId).countDown();
        }
    }
}
