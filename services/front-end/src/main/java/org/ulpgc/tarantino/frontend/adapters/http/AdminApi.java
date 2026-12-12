package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.core.commands.OperationCatalog;
import org.ulpgc.tarantino.devops.core.ports.JobStore;

import java.util.function.Supplier;
import java.util.List;
import java.util.Map;

/** The admin API of the desktop service: its operations and their jobs (SPEC §14.2). */
public final class AdminApi {

    private final OperationCatalog catalog;
    private final JobStore store;
    private final JobRoutes routes;
    private final Supplier<String> localGroup;

    public AdminApi(OperationCatalog catalog, JobRunner jobs, JobStore store) {
        this(catalog, jobs, store, () -> null);
    }

    public AdminApi(OperationCatalog catalog, JobRunner jobs, JobStore store, Supplier<String> localGroup) {
        this.localGroup = localGroup;
        this.catalog = catalog;
        this.store = store;
        this.routes = new JobRoutes(jobs, store);
    }

    public void register(Javalin app) {
        app.get("/api/health", context -> context.json(Map.of("status", "UP")));
        app.get("/api/operations", this::operations);
        app.post("/api/operations/{operation}", this::start);
        app.get("/api/jobs", context -> context.json(Map.of("jobs", store.all())));
        app.get("/api/jobs/{job_id}", context -> routes.job(context, job -> true));
        app.get("/api/jobs/{job_id}/log", context -> routes.log(context, job -> true));
    }

    private void operations(Context context) {
        context.json(Map.of("operations", catalog.all().stream()
                .map(operation -> new OperationView(operation.name().toString(), operation.usage(), operation.changesDeployment()))
                .toList()));
    }

    private void start(Context context) {
        StartRequest request = context.bodyAsClass(StartRequest.class);
        routes.start(context, JobRoutes.operation(context), request.arguments() == null ? List.of() : request.arguments(), resolveGroup(request.group()));
    }

    private String resolveGroup(String requested) {
        String group = localGroup.get();
        return group == null ? requested : group;
    }

    record StartRequest(List<String> arguments, String group) {
    }

    record OperationView(String name, String usage, boolean changesDeployment) {
    }
}
