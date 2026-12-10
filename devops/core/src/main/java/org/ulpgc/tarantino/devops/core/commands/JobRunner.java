package org.ulpgc.tarantino.devops.core.commands;

import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.JobStore;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Starts jobs, one virtual thread each, keeps their state and log in the {@link JobStore} as they run, and lets one job
 * at a time change a group's deployment (SPEC §14.2).
 */
public final class JobRunner {

    private static final int FAILED = 1;

    private final OperationCatalog catalog;
    private final JobStore store;
    private final Clock clock;
    private final Map<String, String> groupLocks = new ConcurrentHashMap<>();

    public JobRunner(OperationCatalog catalog, JobStore store, Clock clock) {
        this.catalog = catalog;
        this.store = store;
        this.clock = clock;
    }

    /** Marks as interrupted the jobs a stopped service left running, so none stays {@code RUNNING} for ever. */
    public void closeInterruptedJobs() {
        store.all().stream()
                .filter(Job::running)
                .forEach(job -> store.save(job.ended(Job.INTERRUPTED, clock.instant())));
    }

    public Job start(OperationName name, List<String> arguments, String group) {
        Operation operation = catalog.find(name).orElseThrow(() -> new NoSuchElementException("No operation " + name));
        Job job = Job.started(UUID.randomUUID().toString(), name, arguments, group, clock.instant());
        if (operation.changesDeployment()) {
            lock(group, job.jobId());
        }
        store.save(job);
        Thread.ofVirtual().name("job-" + job.jobId()).start(() -> execute(operation, job));
        return job;
    }

    private void lock(String group, String jobId) {
        if (group == null) {
            throw new IllegalArgumentException("An operation that changes a deployment needs its group");
        }
        String holder = groupLocks.putIfAbsent(group, jobId);
        if (holder != null) {
            throw new GroupBusyException(group, holder);
        }
    }

    private void execute(Operation operation, Job started) {
        AtomicReference<Job> current = new AtomicReference<>(started);
        OperationOutput output = new OperationOutput() {
            @Override
            public void line(String text) {
                store.append(started.jobId(), text);
            }

            @Override
            public void run(String runId) {
                store.save(current.updateAndGet(job -> job.withRun(runId)));
            }
        };
        int code = FAILED;
        try {
            code = operation.run(started.arguments(), output);
        } catch (Exception failure) {
            output.line("Failed: " + failure);
        } finally {
            if (operation.changesDeployment()) {
                groupLocks.remove(started.group(), started.jobId());
            }
            store.save(current.get().ended(code, clock.instant()));
        }
    }
}
