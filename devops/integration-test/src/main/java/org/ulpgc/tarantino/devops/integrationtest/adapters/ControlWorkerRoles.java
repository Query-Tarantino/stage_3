package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.devops.deployment.commands.GroupRoles;
import org.ulpgc.tarantino.devops.integrationtest.ports.WorkerRoles;

import java.io.UncheckedIOException;
import java.util.List;

/** A worker's roles through the group's gateways, as the {@code Clúster y roles} tab sets them (SPEC §6.5). */
public final class ControlWorkerRoles implements WorkerRoles {

    private final GroupRoles roles;

    public ControlWorkerRoles(GroupRoles roles) {
        this.roles = roles;
    }

    @Override
    public boolean assign(String workerId, List<String> workerRoles) {
        try {
            roles.assign(workerId, workerRoles);
            return true;
        } catch (UncheckedIOException unreachable) {
            return false;
        }
    }
}
