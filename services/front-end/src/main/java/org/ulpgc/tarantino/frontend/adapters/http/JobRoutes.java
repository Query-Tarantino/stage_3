package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.core.commands.GroupBusyException;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.JobStore;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.Predicate;

/** Starting, reading and stopping a job and reading its log, as the admin API and the peer API answer them (SPEC §14.2 and §14.4). */
final class JobRoutes {

    static final String JOB_ID = "job_id";
    private static final String UUID = "[0-9a-f-]{36}";
    private static final String OPERATION = "operation";

    private final JobRunner jobs;
    private final JobStore store;

    JobRoutes(JobRunner jobs, JobStore store) {
        this.jobs = jobs;
        this.store = store;
    }

    void start(Context context, OperationName name, List<String> arguments, String group) {
        try {
            context.status(HttpStatus.ACCEPTED).json(jobs.start(name, arguments, group));
        } catch (NoSuchElementException unknown) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, OPERATION, unknown.getMessage());
        } catch (GroupBusyException busy) {
            throw new ProblemException(ProblemCode.GROUP_BUSY, busy.getMessage());
        }
    }

    void job(Context context, Predicate<Job> visible) {
        find(context, visible).ifPresentOrElse(context::json, () -> context.status(HttpStatus.NOT_FOUND));
    }

    void log(Context context, Predicate<Job> visible) {
        long from = context.queryParamAsClass("from", Long.class).getOrDefault(0L);
        find(context, visible).ifPresentOrElse(job -> context.contentType("text/plain; charset=utf-8").result(store.log(job.jobId(), from)),
                () -> context.status(HttpStatus.NOT_FOUND));
    }

    void stop(Context context, Predicate<Job> visible) {
        Optional<Job> running = find(context, visible).filter(Job::running).filter(job -> jobs.stop(job.jobId()));
        running.ifPresentOrElse(job -> context.status(HttpStatus.ACCEPTED).json(job), () -> context.status(HttpStatus.NOT_FOUND));
    }

    static OperationName operation(Context context) {
        try {
            return OperationName.parse(context.pathParam(OPERATION));
        } catch (IllegalArgumentException invalid) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, OPERATION, invalid.getMessage());
        }
    }

    private Optional<Job> find(Context context, Predicate<Job> visible) {
        String jobId = context.pathParam(JOB_ID);
        if (!jobId.matches(UUID)) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, JOB_ID, "A job id is a UUID");
        }
        return store.find(jobId).filter(visible);
    }
}
