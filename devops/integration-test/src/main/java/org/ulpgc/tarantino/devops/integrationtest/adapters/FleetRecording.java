package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;
import org.ulpgc.tarantino.devops.integrationtest.ports.Recording;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/**
 * {@code monitor.node-samples containers} and {@code host} on every node seat of the group, each job's lines written into
 * the run by {@link NodeSampleFiles} until {@link #stop()} stops the jobs (SPEC §9, §14.7). A stream that ended before it
 * was stopped, or not as a stopped job ends, failed.
 */
final class FleetRecording implements Recording {

    static final OperationName NODE_SAMPLES = OperationName.parse("monitor.node-samples");
    private static final String CONTAINERS = "containers";
    private static final String HOST = "host";

    private final NodeFleet fleet;
    private final ExecutorService streams = Executors.newVirtualThreadPerTaskExecutor();
    private final List<SampleJob> jobs = new ArrayList<>();

    private FleetRecording(NodeFleet fleet) {
        this.fleet = fleet;
    }

    static Recording start(NodeFleet fleet, Group group, Path runDirectory, Clock clock) {
        FleetRecording recording = new FleetRecording(fleet);
        try {
            group.nodes().forEach(node -> {
                NodeSampleFiles files = new NodeSampleFiles(runDirectory, node.seat().id(), clock);
                recording.start(group, node, CONTAINERS, files.containers());
                recording.start(group, node, HOST, files.host());
            });
            return recording;
        } catch (RuntimeException notStarted) {
            recording.stopStarted();
            throw notStarted;
        }
    }

    @Override
    public int stop() throws InterruptedException {
        stopStarted();
        int failed = 0;
        for (SampleJob job : jobs) {
            failed += stoppedAsAsked(job) ? 0 : 1;
        }
        streams.close();
        return failed;
    }

    private void start(Group group, Member node, String stream, Consumer<String> rows) {
        String jobId = fleet.start(node, group.groupId(), NODE_SAMPLES, List.of(stream));
        jobs.add(new SampleJob(node, jobId, streams.submit(() -> fleet.await(node, jobId, rows))));
    }

    private void stopStarted() {
        jobs.forEach(job -> fleet.stop(job.node(), job.jobId()));
    }

    private static boolean stoppedAsAsked(SampleJob job) throws InterruptedException {
        try {
            return job.exit().get() == Job.INTERRUPTED;
        } catch (ExecutionException failed) {
            return false;
        }
    }

    private record SampleJob(Member node, String jobId, Future<Integer> exit) {
    }
}
