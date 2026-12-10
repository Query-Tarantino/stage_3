package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.core.commands.GroupBusyException;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.core.commands.OperationCatalog;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.JobStore;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

/** The admin API of the desktop service: its operations and their jobs (SPEC §14.2). */
public final class AdminApi {

    private static final String JOB_ID = "job_id";
    private static final String UUID = "[0-9a-f-]{36}";

    private final OperationCatalog catalog;
    private final JobRunner jobs;
    private final JobStore store;

    public AdminApi(OperationCatalog catalog, JobRunner jobs, JobStore store) {
        this.catalog = catalog;
        this.jobs = jobs;
        this.store = store;
    }

    public void register(Javalin app) {
        app.get("/api/health", context -> context.json(Map.of("status", "UP")));
        app.get("/api/operations", this::operations);
        app.post("/api/operations/{operation}", this::start);
        app.get("/api/jobs", context -> context.json(Map.of("jobs", store.all())));
        app.get("/api/jobs/{job_id}", context -> job(context).ifPresentOrElse(context::json, () -> context.status(HttpStatus.NOT_FOUND)));
        app.get("/api/jobs/{job_id}/log", this::log);
    }

    private void operations(Context context) {
        context.json(Map.of("operations", catalog.all().stream()
                .map(operation -> new OperationView(operation.name().toString(), operation.usage(), operation.changesDeployment()))
                .toList()));
    }

    private void start(Context context) {
        OperationName name = parse(context.pathParam("operation"));
        StartRequest request = context.bodyAsClass(StartRequest.class);
        List<String> arguments = request.arguments() == null ? List.of() : request.arguments();
        try {
            context.status(HttpStatus.ACCEPTED).json(jobs.start(name, arguments, request.group()));
        } catch (NoSuchElementException unknown) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, "operation", unknown.getMessage());
        } catch (GroupBusyException busy) {
            throw new ProblemException(ProblemCode.GROUP_BUSY, busy.getMessage());
        }
    }

    private Optional<Job> job(Context context) {
        return store.find(jobId(context));
    }

    private void log(Context context) {
        long from = context.queryParamAsClass("from", Long.class).getOrDefault(0L);
        job(context).ifPresentOrElse(job -> context.contentType("text/plain; charset=utf-8").result(store.log(job.jobId(), from)),
                () -> context.status(HttpStatus.NOT_FOUND));
    }

    private static String jobId(Context context) {
        String jobId = context.pathParam(JOB_ID);
        if (!jobId.matches(UUID)) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, JOB_ID, "A job id is a UUID");
        }
        return jobId;
    }

    private static OperationName parse(String name) {
        try {
            return OperationName.parse(name);
        } catch (IllegalArgumentException invalid) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, "operation", invalid.getMessage());
        }
    }

    record StartRequest(List<String> arguments, String group) {
    }

    record OperationView(String name, String usage, boolean changesDeployment) {
    }
}
