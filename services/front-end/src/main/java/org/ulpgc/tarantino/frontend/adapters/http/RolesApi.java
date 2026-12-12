package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.deployment.commands.GroupRoles;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterRoles;

import java.util.List;
import java.util.Optional;

import static org.ulpgc.tarantino.frontend.adapters.http.EnrollmentProblems.translated;

/** Step 3: the role cards of this computer's workers and the group's needed roles (SPEC §14.3). */
public final class RolesApi {

    private final GroupRoles roles;

    public RolesApi(GroupRoles roles) {
        this.roles = roles;
    }

    public void register(Javalin app) {
        app.get("/api/roles", context -> context.json(translated(() -> new RolesView(roles.node().orElse(null), roles.current()))));
        app.put("/api/roles/{worker_id}", this::assign);
    }

    private void assign(Context context) {
        List<String> wanted = Optional.ofNullable(context.bodyAsClass(RoleChoice.class).roles())
                .orElseThrow(() -> new ProblemException(ProblemCode.MISSING_PARAMETER, "roles", "Send the worker's roles"));
        try {
            context.json(translated(() -> roles.assign(context.pathParam("worker_id"), wanted)));
        } catch (IllegalArgumentException refused) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, "roles", refused.getMessage());
        }
    }

    record RolesView(String node, ClusterRoles cluster) {
    }

    record RoleChoice(List<String> roles) {
    }
}
