package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.GroupDirectory;
import org.ulpgc.tarantino.devops.deployment.model.group.Announcement;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Membership;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static org.ulpgc.tarantino.frontend.adapters.http.EnrollmentProblems.translated;

/** Steps 1 and 2 of the setup: the groups on the LAN, this computer's group and its seat (SPEC §14.3). */
public final class GroupApi {

    private final Enrollment enrollment;
    private final GroupDirectory directory;

    public GroupApi(Enrollment enrollment, GroupDirectory directory) {
        this.enrollment = enrollment;
        this.directory = directory;
    }

    public void register(Javalin app) {
        app.get("/api/group", context -> context.json(view()));
        app.post("/api/group", context -> context.json(translated(() -> enrollment.create(newGroupName()))));
        app.post("/api/group/join", this::join);
        app.put("/api/group/seat", this::claim);
        app.delete("/api/group/seat", context -> context.json(translated(enrollment::release)));
    }

    private void join(Context context) {
        String code = context.bodyAsClass(JoinCode.class).code();
        if (code == null || code.isBlank()) {
            throw new ProblemException(ProblemCode.MISSING_PARAMETER, "code", "Write the group's code or its computer's address");
        }
        try {
            context.json(translated(() -> enrollment.join(code)));
        } catch (IllegalArgumentException notACode) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, "code", notACode.getMessage());
        }
    }

    private void claim(Context context) {
        String seat = context.bodyAsClass(SeatChoice.class).seat();
        try {
            Seat chosen = Seat.of(seat == null ? "" : seat.toLowerCase(Locale.ROOT));
            context.json(translated(() -> enrollment.claim(chosen)));
        } catch (IllegalArgumentException notASeat) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, "seat", notASeat.getMessage());
        }
    }

    private String newGroupName() {
        return directory.nameForNewGroup().orElseThrow(() ->
                new ProblemException(ProblemCode.INVALID_PARAMETER, "name", "Groups A and B are both on this LAN"));
    }

    private GroupView view() {
        Optional<Membership> membership = enrollment.membership();
        return new GroupView(enrollment.machine().machineId(), enrollment.machine().hostname(), enrollment.machine().address(),
                membership.map(current -> current.registry().code(current.groupId())).orElse(null),
                membership.map(Membership::copy).orElse(null),
                directory.visible(), directory.nameForNewGroup().orElse(null));
    }

    record GroupView(String machineId, String hostname, String address, String code, Group group, List<Announcement> groups,
                     String nameForNewGroup) {
    }

    record JoinCode(String code) {
    }

    record SeatChoice(String seat) {
    }
}
