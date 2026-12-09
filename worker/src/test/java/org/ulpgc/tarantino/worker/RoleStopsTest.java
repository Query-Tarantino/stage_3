package org.ulpgc.tarantino.worker;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.roles.Role;
import org.ulpgc.tarantino.common.roles.RoleNames;
import org.ulpgc.tarantino.common.roles.RoleState;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoleStopsTest {

    private static final Duration A_LEASE = Duration.ofSeconds(10);
    private static final Duration SHORT_WAIT = Duration.ofMillis(300);

    @Test
    void aRoleThatIgnoresStopWhileStartingIsStoppedOnceItIsActive() {
        SlowStart indexer = new SlowStart(1);

        assertTrue(RoleStops.stopAll(List.of(indexer), A_LEASE));

        assertEquals(RoleState.STOPPED, indexer.state());
    }

    @Test
    void aRoleThatNeverLeavesStartingIsLeftBehindOnceTheWaitIsOver() {
        SlowStart query = new SlowStart(Integer.MAX_VALUE);
        long started = System.nanoTime();

        assertFalse(RoleStops.stopAll(List.of(query), SHORT_WAIT));

        assertTrue(Duration.ofNanos(System.nanoTime() - started).compareTo(SHORT_WAIT) >= 0);
        assertEquals(RoleState.STARTING, query.state());
    }

    @Test
    void rolesAlreadyStoppedNeedNoWait() {
        assertTrue(RoleStops.stopAll(List.of(new SlowStart(0)), Duration.ZERO));
    }

    /**
     * A role that ignores {@code stop()} while {@code STARTING}, as {@code IndexerRole} does, and becomes {@code ACTIVE}
     * after that many ignored calls; once {@code ACTIVE}, {@code stop()} stops it.
     */
    private static final class SlowStart implements Role {

        private RoleState state;
        private int ignoredStopsLeft;

        private SlowStart(int ignoredStopsBeforeActive) {
            this.ignoredStopsLeft = ignoredStopsBeforeActive;
            this.state = ignoredStopsBeforeActive == 0 ? RoleState.STOPPED : RoleState.STARTING;
        }

        @Override
        public String name() {
            return RoleNames.QUERY;
        }

        @Override
        public void start() {
        }

        @Override
        public void stop() {
            if (state == RoleState.ACTIVE) {
                state = RoleState.STOPPED;
            } else if (state == RoleState.STARTING && --ignoredStopsLeft == 0) {
                state = RoleState.ACTIVE;
            }
        }

        @Override
        public RoleState state() {
            return state;
        }
    }
}
