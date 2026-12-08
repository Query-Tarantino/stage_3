package org.ulpgc.tarantino.common.operations;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.time.Clock;

/**
 * Writes the {@code leader} line of SPEC §4.8 when a {@code control} instance takes or loses the leadership (SPEC §5.3).
 * The instance is the {@code holder}, so the line carries only its node after it.
 */
public class LeaderLog {

    private static final Logger LOGGER = LoggerFactory.getLogger(LeaderLog.class);
    private static final String FOLLOWER = "FOLLOWER";
    private static final String LEADER = "LEADER";

    private final WorkerIdentity identity;
    private final Clock clock;

    public LeaderLog(WorkerIdentity identity) {
        this(identity, Clock.systemUTC());
    }

    LeaderLog(WorkerIdentity identity, Clock clock) {
        this.identity = identity;
        this.clock = clock;
    }

    public void tookLeadership(long term) {
        LOGGER.info(tookLine(term));
    }

    public void lostLeadership(long term) {
        LOGGER.info(lostLine(term));
    }

    String tookLine(long term) {
        return line(FOLLOWER, LEADER, term);
    }

    String lostLine(long term) {
        return line(LEADER, FOLLOWER, term);
    }

    private String line(String from, String to, long term) {
        return "leader holder=%s from=%s to=%s term=%d at=%s node=%s".formatted(identity.workerId(), from, to, term,
                clock.instant(), identity.node());
    }
}
