package org.ulpgc.tarantino.devops.core.model;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

/** One run of an operation, from the CLI or the admin API, kept in the desktop service's home (SPEC §14.2). */
public record Job(String jobId, String operation, List<String> arguments, String group, JobStatus status,
                  Instant startedAt, Instant endedAt, Integer exitCode, List<String> runIds) {

    public static final int INTERRUPTED = 130;
    private static final int SUCCESS = 0;

    public Job {
        arguments = List.copyOf(arguments);
        runIds = List.copyOf(runIds);
    }

    public static Job started(String jobId, OperationName operation, List<String> arguments, String group, Instant now) {
        return new Job(jobId, operation.toString(), arguments, group, JobStatus.RUNNING, now, null, null, List.of());
    }

    public Job withRun(String runId) {
        List<String> runs = runIds.contains(runId) ? runIds : Stream.concat(runIds.stream(), Stream.of(runId)).toList();
        return new Job(jobId, operation, arguments, group, status, startedAt, endedAt, exitCode, runs);
    }

    public Job ended(int code, Instant now) {
        JobStatus outcome = code == SUCCESS ? JobStatus.SUCCEEDED : JobStatus.FAILED;
        return new Job(jobId, operation, arguments, group, outcome, startedAt, now, code, runIds);
    }

    public boolean running() {
        return status == JobStatus.RUNNING;
    }
}
