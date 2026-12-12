package org.ulpgc.tarantino.devops.deployment.model.group;

import java.util.UUID;

/** A computer's identity, created once and kept: its {@code machine_key} authenticates its own requests (SPEC §14.3). */
public record MachineIdentity(String machineId, String machineKey) {

    public static MachineIdentity create() {
        return new MachineIdentity(UUID.randomUUID().toString(), UUID.randomUUID().toString());
    }
}
