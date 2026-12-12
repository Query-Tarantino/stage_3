package org.ulpgc.tarantino.frontend.ports;

import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;

import java.util.List;

/** Where the command line starts a job and follows it: the running desktop service, or this process (SPEC §14.2). */
public interface JobService {

    Job start(OperationName operation, List<String> arguments);

    Job job(String jobId);

    /** The job's log from that byte. */
    String log(String jobId, long from);
}
