package org.ulpgc.tarantino.common.operations;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.roles.RoleState;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorkerLogsTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-21T10:07:10.004Z"), ZoneOffset.UTC);

    @Test
    void writesARoleChangeWithTheKeysOfTheSpecInTheirOrder() {
        RoleLog log = new RoleLog(new WorkerIdentity("n2-w1", "n2"), CLOCK);

        assertEquals("role name=indexer from=STOPPED to=ACTIVE assignment=3 at=2026-11-21T10:07:10.004Z worker=n2-w1 node=n2",
                log.line("indexer", RoleState.STOPPED, RoleState.ACTIVE, 3));
    }

    @Test
    void writesAnAcknowledgedCopyWithItsWholeDigest() {
        ReplicaLog log = new ReplicaLog(new WorkerIdentity("n1-w1", "n1"), CLOCK);
        String sha256 = "9f2c".repeat(16);

        assertEquals("replica book_id=1342 to=n3 bytes=726114 sha256=" + sha256
                        + " took_ms=18 at=2026-11-21T10:07:10.004Z worker=n1-w1 node=n1",
                log.line(1342, "n3", 726_114, sha256, 18));
    }

    @Test
    void writesALeadershipChangeWithTheHolderAndOnlyItsNode() {
        LeaderLog log = new LeaderLog(new WorkerIdentity("control-n2", "n2"), CLOCK);

        assertEquals("leader holder=control-n2 from=FOLLOWER to=LEADER term=4 at=2026-11-21T10:07:10.004Z node=n2",
                log.tookLine(4));
        assertEquals("leader holder=control-n2 from=LEADER to=FOLLOWER term=5 at=2026-11-21T10:07:10.004Z node=n2",
                log.lostLine(5));
    }
}
