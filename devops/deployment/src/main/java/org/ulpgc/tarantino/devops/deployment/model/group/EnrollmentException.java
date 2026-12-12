package org.ulpgc.tarantino.devops.deployment.model.group;

/** Why the registry refused a change, with the registry as it is now so the computer can choose again (SPEC §14.3). */
public final class EnrollmentException extends RuntimeException {

    /** The refusals of the registry, which the peer API turns into its problem codes (SPEC §4.5). */
    public enum Reason {
        NOT_A_MEMBER,
        SEAT_TAKEN,
        GROUP_FULL,
        NO_GROUP,
        ALREADY_IN_A_GROUP
    }

    private final Reason reason;
    private final transient Group current;

    public EnrollmentException(Reason reason, String detail, Group current) {
        super(detail);
        this.reason = reason;
        this.current = current;
    }

    public Reason reason() {
        return reason;
    }

    public Group current() {
        return current;
    }
}
