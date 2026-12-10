package org.ulpgc.tarantino.frontend.adapters.jobs;

import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.JobStore;
import org.ulpgc.tarantino.frontend.ports.JobService;

import java.util.List;

/** Jobs run by this process, kept in {@code TARANTINO_HOME/jobs/} as the service keeps them, when no service is running. */
public final class LocalJobService implements JobService {

    private final JobRunner jobs;
    private final JobStore store;

    public LocalJobService(JobRunner jobs, JobStore store) {
        this.jobs = jobs;
        this.store = store;
    }

    @Override
    public Job start(OperationName operation, List<String> arguments) {
        return jobs.start(operation, arguments, null);
    }

    @Override
    public Job job(String jobId) {
        return store.find(jobId).orElseThrow();
    }

    @Override
    public String log(String jobId, long from) {
        return store.log(jobId, from);
    }
}
