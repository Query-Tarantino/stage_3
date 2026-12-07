package org.ulpgc.tarantino.control.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.operations.LeaderLog;
import org.ulpgc.tarantino.control.model.Leadership;
import org.ulpgc.tarantino.control.ports.LeaderLease;

import java.util.OptionalInt;

/**
 * “Take or renew the leadership” every {@code TARANTINO_LEADER_HEARTBEAT_SECONDS} on the thread {@code leadership}
 * (SPEC §5.3), with a {@code leader} line each time this instance takes or loses it. A write that fails, as when Mongo
 * does not answer, changes nothing and is tried again on the next beat. So a leader cut off from Mongo writes its
 * {@code to=FOLLOWER} line only on the first beat Mongo answers again, which can be well after its lease expired and
 * another instance took it: a fault timeline reads the end of a term from the other instance's {@code to=LEADER} line.
 */
public class LeadershipCommand {

    private static final Logger LOGGER = LoggerFactory.getLogger(LeadershipCommand.class);

    private final LeaderLease lease;
    private final Leadership leadership;
    private final LeaderLog log;
    private final Runnable onTakingTheLeadership;

    public LeadershipCommand(LeaderLease lease, Leadership leadership, LeaderLog log, Runnable onTakingTheLeadership) {
        this.lease = lease;
        this.leadership = leadership;
        this.log = log;
        this.onTakingTheLeadership = onTakingTheLeadership;
    }

    public void execute() {
        try {
            follow(lease.takeOrRenew());
        } catch (RuntimeException e) {
            LOGGER.warn("The leader lease could not be taken or renewed, it is tried again on the next beat: {}", e.getMessage());
        }
    }

    private void follow(OptionalInt term) {
        if (term.equals(leadership.term())) {
            return;
        }
        leadership.term().ifPresent(log::lostLeadership);
        leadership.follow(term);
        term.ifPresent(this::take);
    }

    private void take(int term) {
        log.tookLeadership(term);
        onTakingTheLeadership.run();
    }
}
