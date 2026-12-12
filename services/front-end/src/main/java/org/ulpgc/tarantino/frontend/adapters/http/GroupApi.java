package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.core.commands.GroupBusyException;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.ports.JobStore;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.SeatDownOperation;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.SeatUpOperation;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.GroupDirectory;
import org.ulpgc.tarantino.devops.deployment.model.group.Announcement;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Membership;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import static org.ulpgc.tarantino.frontend.adapters.http.EnrollmentProblems.translated;

/** Steps 1 and 2 of the setup: the groups on the LAN, this computer's group and its seat (SPEC §14.3). */
public final class GroupApi {

    private static final Set<String> SEAT_OPERATIONS = Set.of(SeatUpOperation.NAME.toString(), SeatDownOperation.NAME.toString());
    private static final int ACCEPTED = 202;

    private final Enrollment enrollment;
    private final GroupDirectory directory;
    private final JobRunner jobs;
    private final JobStore jobStore;

    public GroupApi(Enrollment enrollment, GroupDirectory directory, JobRunner jobs, JobStore jobStore) {
        this.enrollment = enrollment;
        this.directory = directory;
        this.jobs = jobs;
        this.jobStore = jobStore;
    }

    public void register(Javalin app) {
        app.get("/api/group", context -> context.json(view()));
        app.post("/api/group", context -> context.json(translated(() -> enrollment.create(newGroupName()))));
        app.post("/api/group/join", this::join);
        app.put("/api/group/seat", this::claim);
        app.delete("/api/group/seat", this::leave);
        app.post("/api/group/seat/retry", context -> context.json(translated(this::retry)));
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

    private void leave(Context context) {
        Optional<Member> me = me();
        if (me.map(Member::seat).filter(Seat::node).isEmpty()) {
            context.json(translated(enrollment::release));
            return;
        }
        try {
            String group = enrollment.membership().orElseThrow().copy().name();
            context.status(ACCEPTED).json(jobs.start(SeatDownOperation.NAME, List.of(), group));
        } catch (GroupBusyException busy) {
            throw new ProblemException(ProblemCode.GROUP_BUSY, busy.getMessage());
        }
    }

    private Group retry() {
        Member me = me().filter(member -> member.seatState() == SeatState.FAILED)
                .orElseThrow(() -> new ProblemException(ProblemCode.INVALID_PARAMETER, "seat", "Only a failed seat is retried"));
        return enrollment.report(SeatState.PREPARING, me.roles());
    }

    private Optional<Member> me() {
        return enrollment.membership().flatMap(membership -> membership.copy().member(enrollment.machine().machineId()));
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
                directory.visible(), directory.nameForNewGroup().orElse(null),
                jobStore.all().stream().filter(job -> SEAT_OPERATIONS.contains(job.operation())).findFirst().orElse(null));
    }

    record GroupView(String machineId, String hostname, String address, String code, Group group, List<Announcement> groups,
                     String nameForNewGroup, Job seatJob) {
    }

    record JoinCode(String code) {
    }

    record SeatChoice(String seat) {
    }
}
