package org.ulpgc.tarantino.common.operations;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.time.Clock;

import static org.ulpgc.tarantino.common.operations.WorkLine.orNotApplicable;

/**
 * Writes the {@code task} line of SPEC §4.8, only for requests that carry {@code X-Tarantino-Trace: 1}: one per
 * {@code TermPostingsTask} in design {@code grid}, by the member that ran it, and one per term in design {@code local}.
 */
public class TaskLog {

    public static final String TERM_POSTINGS = "term-postings";
    public static final String LOCAL_POSTINGS = "local-postings";

    private static final Logger LOGGER = LoggerFactory.getLogger(TaskLog.class);

    private final WorkLine workLine;

    public TaskLog(WorkerIdentity identity) {
        this(identity, Clock.systemUTC());
    }

    TaskLog(WorkerIdentity identity, Clock clock) {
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
}
