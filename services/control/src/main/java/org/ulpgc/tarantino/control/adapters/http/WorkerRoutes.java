package org.ulpgc.tarantino.control.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.control.model.RegisteredWorker;
import org.ulpgc.tarantino.control.ports.Workers;

import java.util.List;

/**
 * {@code GET /control/workers} and {@code PUT /control/workers/{worker_id}/roles} (SPEC §6.5 and §13.2). Any
 * {@code control} instance answers them, and only a request changes an assignment: {@code control} never does it on its
 * own.
 */
public class WorkerRoutes {

    private static final String WORKER_ID = "worker_id";

    private final Workers workers;

    public WorkerRoutes(Workers workers) {
        this.workers = workers;
    }

    public void register(Javalin app) {
        app.get("/control/workers", context -> context.json(new WorkersBody(workers.all())));
        app.put("/control/workers/{" + WORKER_ID + "}/roles", this::assign);
    }

    /** “Assign roles”, answered with the worker as the list shows it, or {@code 404} for a worker that never registered. */
    private void assign(Context context) {
        List<String> roles = RolesBody.parse(context.body());
        String workerId = context.pathParam(WORKER_ID);
        context.json(workers.assign(workerId, roles)
                .orElseThrow(() -> new ProblemException(ProblemCode.WORKER_NOT_FOUND, "No worker " + workerId + " ever registered")));
    }

    record WorkersBody(List<RegisteredWorker> workers) {
    }
}
