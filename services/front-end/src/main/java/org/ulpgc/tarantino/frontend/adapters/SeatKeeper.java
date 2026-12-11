package org.ulpgc.tarantino.frontend.adapters;

import org.ulpgc.tarantino.devops.core.commands.GroupBusyException;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.SeatUpOperation;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.GroupRoles;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Membership;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;

import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Starts {@code deployment.seat-up} when this computer's node seat was just claimed or retried, and when the quorum
 * it was waiting for is complete (SPEC §14.3). A failed seat waits for {@code Reintentar}. A running seat tells its
 * group the roles its workers have active whenever they change.
 */
public final class SeatKeeper implements AutoCloseable {

    private static final Duration EVERY = Duration.ofSeconds(2);

    private final Enrollment enrollment;
    private final JobRunner jobs;
    private final GroupRoles roles;
    private final ScheduledExecutorService schedule = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("seat-keeper").factory());

    public SeatKeeper(Enrollment enrollment, JobRunner jobs, GroupRoles roles) {
        this.enrollment = enrollment;
        this.jobs = jobs;
        this.roles = roles;
    }

    public SeatKeeper start() {
        schedule.scheduleWithFixedDelay(this::keep, EVERY.toMillis(), EVERY.toMillis(), TimeUnit.MILLISECONDS);
        return this;
    }

    @Override
    public void close() {
        schedule.shutdownNow();
    }

    private void keep() {
        try {
            var current = enrollment.refresh();
            current.flatMap(group -> group.member(enrollment.machine().machineId()))
                    .filter(me -> me.peerPort() != enrollment.machine().peerPort() || !me.address().equals(enrollment.machine().address()))
                    .ifPresent(me -> enrollment.report(me.seatState(), me.roles()));
            current.filter(this::due).ifPresent(group ->
                    jobs.start(SeatUpOperation.NAME, List.of(), group.name()));
            enrollment.membership().map(Membership::copy).flatMap(group -> group.member(enrollment.machine().machineId()))
                    .filter(member -> member.seatState() == SeatState.RUNNING).ifPresent(this::reportRoles);
        } catch (GroupBusyException | IllegalStateException | UncheckedIOException notThisTime) {
            return;
        }
    }

    private void reportRoles(Member me) {
        roles.activeHere().filter(active -> !active.equals(me.roles()))
                .ifPresent(active -> enrollment.report(SeatState.RUNNING, active));
    }

    private boolean due(Group group) {
        Optional<Member> me = group.member(enrollment.machine().machineId()).filter(member -> member.seat() != null && member.seat().node());
        return me.map(Member::seatState).filter(state -> state == SeatState.PREPARING
                || state == SeatState.WAITING_QUORUM && group.missingQuorum().isEmpty()).isPresent();
    }
}
