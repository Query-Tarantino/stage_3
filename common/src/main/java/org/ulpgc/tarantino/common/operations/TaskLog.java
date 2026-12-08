package org.ulpgc.tarantino.common.operations;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.time.Clock;

import static org.ulpgc.tarantino.common.operations.WorkLine.orNotApplicable;

/**
 * Writes the {@code task} lines of SPEC §4.8, only for requests that carry {@code X-Tarantino-Trace: 1}. In design
 * {@code grid}, one {@code term-postings} line per {@code TermPostingsTask} by the member that ran it, and one
 * {@code term-postings-rpc} line per submitted task by the worker that submitted it; in design {@code local}, one per
 * term.
 */
public class TaskLog {

    public static final String TERM_POSTINGS = "term-postings";
    public static final String LOCAL_POSTINGS = "local-postings";
    public static final String TERM_POSTINGS_RPC = "term-postings-rpc";

    private static final Logger LOGGER = LoggerFactory.getLogger(TaskLog.class);

    private final WorkerIdentity identity;
    private final WorkLine workLine;

    public TaskLog(WorkerIdentity identity) {
        this(identity, Clock.systemUTC());
    }

    TaskLog(WorkerIdentity identity, Clock clock) {
        this.identity = identity;
        this.workLine = new WorkLine(identity, clock);
    }

    /** {@code name} is {@link #TERM_POSTINGS} or {@link #LOCAL_POSTINGS}, and {@code postings} the books it read. */
    public void write(String name, String requestId, String term, int postings, long tookMicros) {
        LOGGER.info(line(name, requestId, term, postings, tookMicros));
    }

    String line(String name, String requestId, String term, int postings, long tookMicros) {
        return "task name=%s request_id=%s term=%s postings=%d took_us=%d %s".formatted(name, orNotApplicable(requestId), term,
                postings, tookMicros, workLine.end());
    }

    /** The {@code term-postings-rpc} line of one task this worker submitted; {@code remote} compares with this worker. */
    public void write(TermPostingsCall call) {
        LOGGER.info(line(call));
    }

    String line(TermPostingsCall call) {
        String owner = call.status() == TermPostingsCall.Status.OK ? call.owner() : null;
        return ("task name=%s request_id=%s term=%s status=%s target_owner=%s target_remote=%s owner=%s remote=%s "
                + "roundtrip_us=%d %s").formatted(TERM_POSTINGS_RPC, orNotApplicable(call.requestId()), call.term(),
                call.status().value(), orNotApplicable(call.targetOwner()), remote(call.targetOwner()),
                orNotApplicable(owner), remote(owner), call.roundtripMicros(), workLine.end());
    }

    private String remote(String workerId) {
        return orNotApplicable(workerId == null ? null : !workerId.equals(identity.workerId()));
    }
}
