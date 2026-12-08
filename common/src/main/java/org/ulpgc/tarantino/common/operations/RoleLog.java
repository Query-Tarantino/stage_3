package org.ulpgc.tarantino.common.operations;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.roles.RoleState;

import java.time.Clock;

/** Writes the {@code role} line of SPEC §4.8 for each change of a role's state on a worker (SPEC §13.3). */
public class RoleLog {

    private static final Logger LOGGER = LoggerFactory.getLogger(RoleLog.class);

    private final WorkLine workLine;

    public RoleLog(WorkerIdentity identity) {
        this(identity, Clock.systemUTC());
    }

    RoleLog(WorkerIdentity identity, Clock clock) {
        this.workLine = new WorkLine(identity, clock);
    }

    /** {@code assignment} is the number of the assignment the change carries out (SPEC §13.2). */
    public void write(String role, RoleState from, RoleState to, long assignment) {
        LOGGER.info(line(role, from, to, assignment));
    }

    String line(String role, RoleState from, RoleState to, long assignment) {
        return "role name=%s from=%s to=%s assignment=%d %s".formatted(role, from, to, assignment, workLine.end());
    }
}
