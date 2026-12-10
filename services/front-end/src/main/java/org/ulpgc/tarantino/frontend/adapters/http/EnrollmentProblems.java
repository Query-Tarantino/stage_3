package org.ulpgc.tarantino.frontend.adapters.http;

import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException;

import java.io.UncheckedIOException;
import java.util.function.Supplier;

/** A refused change to a group as the problem of SPEC §4.5, and an unreachable registry as {@code DEPENDENCY_UNAVAILABLE}. */
final class EnrollmentProblems {

    private static final String GROUP_ID = "group_id";

    private EnrollmentProblems() {
    }

    static <T> T translated(Supplier<T> change) {
        try {
            return change.get();
        } catch (EnrollmentException refused) {
            throw problem(refused);
        } catch (UncheckedIOException unreachable) {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, unreachable.getMessage());
        }
    }

    private static ProblemException problem(EnrollmentException refused) {
        return switch (refused.reason()) {
            case NOT_A_MEMBER -> new ProblemException(ProblemCode.NOT_A_MEMBER, refused.getMessage());
            case SEAT_TAKEN, GROUP_FULL -> new ProblemException(ProblemCode.SEAT_TAKEN, refused.getMessage());
            case NO_GROUP, ALREADY_IN_A_GROUP -> new ProblemException(ProblemCode.INVALID_PARAMETER, GROUP_ID, refused.getMessage());
        };
    }
}
