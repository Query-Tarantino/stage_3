package org.ulpgc.tarantino.devops.deployment.ports;

import org.ulpgc.tarantino.devops.deployment.model.group.MachineIdentity;
import org.ulpgc.tarantino.devops.deployment.model.group.Membership;

import java.util.Optional;

/** This computer's {@code machine.json}, created once, and its {@code membership.json} (SPEC §14.3). */
public interface MachineStore {

    MachineIdentity identity();

    Optional<Membership> membership();

    void save(Membership membership);
}
