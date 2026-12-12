package org.ulpgc.tarantino.devops.core.ports;

import org.ulpgc.tarantino.devops.core.model.Job;

import java.util.List;
import java.util.Optional;

/** Where the jobs and their logs are kept, so a reloaded page or a restarted service finds them (SPEC §14.2). */
public interface JobStore {

    void save(Job job);

    Optional<Job> find(String jobId);

    List<Job> all();

    void append(String jobId, String line);

    /** The log from byte {@code from} on, as UTF-8 text. */
    String log(String jobId, long from);
}
