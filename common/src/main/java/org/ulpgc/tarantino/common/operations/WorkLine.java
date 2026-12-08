package org.ulpgc.tarantino.common.operations;

import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.time.Clock;
import java.util.Objects;

/** What every line of SPEC §4.8 that proves work ends with: when it was written, and the worker and node that did it. */
final class WorkLine {

    private static final String NOT_APPLICABLE = "-";

    private final WorkerIdentity identity;
    private final Clock clock;

    WorkLine(WorkerIdentity identity, Clock clock) {
        this.identity = identity;
        this.clock = clock;
    }

    String end() {
        return "at=%s worker=%s node=%s".formatted(clock.instant(), identity.workerId(), identity.node());
    }

    static String orNotApplicable(Object value) {
        return Objects.toString(value, NOT_APPLICABLE);
    }
}
