package org.ulpgc.tarantino.devops.integrationtest.ports;

import java.util.List;

/** {@code PUT /control/workers/{worker_id}/roles} through the group's gateways (SPEC §6.5). */
public interface WorkerRoles {

    /** {@code false} when control did not take the new list. */
    boolean assign(String workerId, List<String> roles);
}
