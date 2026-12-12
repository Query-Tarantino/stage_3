package org.ulpgc.tarantino.worker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.roles.Role;
import org.ulpgc.tarantino.common.roles.RoleState;

import java.time.Duration;
import java.util.Collection;
import java.util.List;

/**
 * Stops the roles of a closing worker (SPEC §13.3). {@code stop()} is asked again on every look until each role is
 * {@code STOPPED}, because a role may ignore it while {@code STARTING} and only stop once it is {@code ACTIVE}. The wait
 * ends after {@code within}, a lease: by then whatever the roles held has expired and {@code control} redoes it.
 */
final class RoleStops {

    private static final Logger LOGGER = LoggerFactory.getLogger(RoleStops.class);
    private static final Duration LOOK_EVERY = Duration.ofMillis(100);

    private RoleStops() {
    }

    /** Whether every role stopped within {@code within}. */
    static boolean stopAll(Collection<Role> roles, Duration within) {
        long deadline = System.nanoTime() + within.toNanos();
        while (!running(roles).isEmpty()) {
            if (System.nanoTime() >= deadline) {
                LOGGER.warn("Roles {} did not stop within {} s; the worker closes without them", running(roles), within.toSeconds());
                return false;
            }
            roles.forEach(Role::stop);
            if (!pause()) {
                return false;
            }
        }
        return true;
    }

    private static List<String> running(Collection<Role> roles) {
        return roles.stream().filter(role -> role.state() != RoleState.STOPPED).map(Role::name).toList();
    }

    private static boolean pause() {
        try {
            Thread.sleep(LOOK_EVERY);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
