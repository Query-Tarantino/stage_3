package org.ulpgc.tarantino.common.operations;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.time.Clock;

import static org.ulpgc.tarantino.common.operations.WorkLine.orNotApplicable;

/** Writes one INFO line per transition with the keys of SPEC §4.8 in their order, from which {@code bench} measures. */
public class TransitionLog {

    private static final Logger LOGGER = LoggerFactory.getLogger(TransitionLog.class);

    private final WorkLine workLine;

    public TransitionLog(WorkerIdentity identity) {
        this(identity, Clock.systemUTC());
    }

    TransitionLog(WorkerIdentity identity, Clock clock) {
        this.workLine = new WorkLine(identity, clock);
    }

    public void write(Transition transition) {
        LOGGER.info(line(transition));
    }

    String line(Transition transition) {
        return "transition entity=%s id=%s from=%s to=%s batch_id=%s generation=%s enqueued_at=%s %s".formatted(
                transition.entity(), transition.id(), orNotApplicable(transition.from()), transition.to(),
                orNotApplicable(transition.batchId()), orNotApplicable(transition.generation()),
                orNotApplicable(transition.enqueuedAt()), workLine.end());
    }
}
