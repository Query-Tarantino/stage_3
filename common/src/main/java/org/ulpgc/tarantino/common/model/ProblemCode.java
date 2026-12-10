package org.ulpgc.tarantino.common.model;

/** The {@code code} of a Problem Details error and its HTTP status (SPEC §4.5 and §6.6). */
public enum ProblemCode {
    MISSING_PARAMETER(400),
    INVALID_PARAMETER(400),
    BOOK_NOT_FOUND(404),
    WORKER_NOT_FOUND(404),
    NOT_DOWNLOADED(409),
    NOT_READY(503),
    DEPENDENCY_UNAVAILABLE(503),
    NOT_A_MEMBER(403),
    SEAT_TAKEN(409),
    GROUP_BUSY(409);

    private final int status;

    ProblemCode(int status) {
        this.status = status;
    }

    public int status() {
        return status;
    }
}
