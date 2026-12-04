package org.ulpgc.tarantino.control.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.operations.LeaderLog;
import org.ulpgc.tarantino.control.ports.LeaderLease;

import java.util.OptionalInt;

/**
 * “Take or renew the leadership” every {@code TARANTINO_LEADER_HEARTBEAT_SECONDS} on the thread {@code leadership}
 * (SPEC §5.3), with a {@code leader} line each time this instance takes or loses it. A write that fails, as when Mongo
 * does not answer, changes nothing and is tried again on the next beat.
 */
public class LeadershipCommand {

    private static final Logger LOGGER = LoggerFactory.getLogger(LeadershipCommand.class);

    private final LeaderLease lease;
    private final LeaderLog log;
    private final Runnable onTakingTheLeadership;
    private volatile OptionalInt leadingTerm = OptionalInt.empty();

    public LeadershipCommand(LeaderLease lease, LeaderLog log, Runnable onTakingTheLeadership) {
        this.lease = lease;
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

    /** The term this instance led in at its last beat, or empty while it follows. */
    public OptionalInt leadingTerm() {
        return leadingTerm;
    }

    private void follow(OptionalInt term) {
        if (term.equals(leadingTerm)) {
            return;
        }
        leadingTerm.ifPresent(log::lostLeadership);
        leadingTerm = term;
        term.ifPresent(this::take);
    }

    private void take(int term) {
        log.tookLeadership(term);
        onTakingTheLeadership.run();
    }
}
