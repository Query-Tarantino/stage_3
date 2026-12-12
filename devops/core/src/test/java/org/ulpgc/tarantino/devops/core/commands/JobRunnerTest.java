package org.ulpgc.tarantino.devops.core.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.adapters.FileJobStore;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.JobStatus;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

class JobRunnerTest {

    private static final OperationName DEPLOY = OperationName.parse("deployment.deploy");
    private static final OperationName STATUS = OperationName.parse("monitor.status");
    private static final Duration WAIT = Duration.ofSeconds(10);

    @TempDir
    Path home;

    private final CountDownLatch release = new CountDownLatch(1);

    @Test
    void keepsTheLogTheRunsAndTheExitCodeOfAJob() throws Exception {
        FileJobStore store = new FileJobStore(home);
        JobRunner runner = runner(store, operation(STATUS, false, 0));

        Job started = runner.start(STATUS, List.of("local"), "A");
        Job ended = awaitEnd(store, started.jobId());

        assertEquals(JobStatus.SUCCEEDED, ended.status());
        assertEquals(List.of("20261210-120000-e2e-local-abc1234"), ended.runIds());
        assertEquals("working on local" + System.lineSeparator(), store.log(started.jobId(), 0));
    }

    @Test
    void refusesASecondDeploymentChangeOnTheSameGroupButNotOnTheOther() throws Exception {
        FileJobStore store = new FileJobStore(home);
        JobRunner runner = runner(store, operation(DEPLOY, true, 0));

        Job first = runner.start(DEPLOY, List.of(), "A");
        GroupBusyException refused = assertThrows(GroupBusyException.class, () -> runner.start(DEPLOY, List.of(), "A"));
        Job other = runner.start(DEPLOY, List.of(), "B");
        release.countDown();

        assertEquals(first.jobId(), refused.holder());
        assertEquals(JobStatus.SUCCEEDED, awaitEnd(store, other.jobId()).status());
        awaitEnd(store, first.jobId());
        assertEquals(JobStatus.SUCCEEDED, awaitEnd(store, runner.start(DEPLOY, List.of(), "A").jobId()).status());
    }

    @Test
    void releasesTheGroupWhenTheJobCannotBeSaved() throws Exception {
        FileJobStore store = new FileJobStore(home);
        JobRunner runner = runner(store, operation(DEPLOY, true, 0));
        Path blocked = java.nio.file.Files.createFile(home.resolve("jobs"));

        assertThrows(java.io.UncheckedIOException.class, () -> runner.start(DEPLOY, List.of(), "A"));
        java.nio.file.Files.delete(blocked);
        release.countDown();

        assertEquals(JobStatus.SUCCEEDED, awaitEnd(store, runner.start(DEPLOY, List.of(), "A").jobId()).status());
    }

    @Test
    void stopsARunningJobWhichEndsInterrupted() throws Exception {
        FileJobStore store = new FileJobStore(home);
        JobRunner runner = runner(store, operation(DEPLOY, true, 0));

        Job running = runner.start(DEPLOY, List.of(), "A");
        boolean stopped = runner.stop(running.jobId());
        Job ended = awaitEnd(store, running.jobId());
        Job next = runner.start(DEPLOY, List.of(), "A");
        release.countDown();

        assertEquals(true, stopped);
        assertEquals(JobStatus.FAILED, ended.status());
        assertEquals(Job.INTERRUPTED, ended.exitCode());
        assertEquals(false, runner.stop(running.jobId()));
        assertEquals(JobStatus.SUCCEEDED, awaitEnd(store, next.jobId()).status());
    }

    @Test
    void marksAJobAStoppedServiceLeftRunningAsInterrupted() {
        FileJobStore store = new FileJobStore(home);
        store.save(Job.started("6f1c1a7e-0000-4000-8000-000000000001", DEPLOY, List.of(), "A", Instant.EPOCH));

        runner(store).closeInterruptedJobs();

        Job closed = store.find("6f1c1a7e-0000-4000-8000-000000000001").orElseThrow();
        assertEquals(JobStatus.FAILED, closed.status());
        assertEquals(Job.INTERRUPTED, closed.exitCode());
    }

    private JobRunner runner(FileJobStore store, Operation... operations) {
        return new JobRunner(new OperationCatalog(List.of(operations)), store, Clock.systemUTC());
    }

    private Operation operation(OperationName name, boolean changesDeployment, int exitCode) {
        return new Operation() {
            @Override
            public OperationName name() {
                return name;
            }

            @Override
            public String usage() {
                return name.toString();
            }

            @Override
            public boolean changesDeployment() {
                return changesDeployment;
            }

            @Override
            public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
                if (changesDeployment) {
                    release.await(WAIT.toSeconds(), TimeUnit.SECONDS);
                    return exitCode;
                }
                output.line("working on " + arguments.getFirst());
                output.run("20261210-120000-e2e-local-abc1234");
                return exitCode;
            }
        };
    }

    private static Job awaitEnd(FileJobStore store, String jobId) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            Job job = store.find(jobId).orElseThrow();
            if (!job.running()) {
                return job;
            }
            Thread.sleep(10);
        }
        return fail("Job " + jobId + " did not end");
    }
}
