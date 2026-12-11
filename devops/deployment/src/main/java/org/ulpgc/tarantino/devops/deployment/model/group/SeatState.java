package org.ulpgc.tarantino.devops.deployment.model.group;

/** Where a member's seat is: none chosen, its processes being prepared, waiting for the quorum, running or failed (SPEC §14.3). */
public enum SeatState {
    PENDING,
    PREPARING,
    WAITING_QUORUM,
    RUNNING,
    STOPPED,
    FAILED
}
