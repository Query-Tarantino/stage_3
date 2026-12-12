package org.ulpgc.tarantino.control.ports;

import org.ulpgc.tarantino.control.model.RegisteredWorker;

import java.util.List;
import java.util.Optional;

/** The registered workers and their assignments (SPEC §4.3 and §13.2). */
public interface Workers {

    /** Every worker that ever registered, alive or not, ordered by {@code worker_id}. */
    List<RegisteredWorker> all();

    /** “Assign roles”: the worker with its new assignment, or empty if it never registered. */
    Optional<RegisteredWorker> assign(String workerId, List<String> roles);
}
