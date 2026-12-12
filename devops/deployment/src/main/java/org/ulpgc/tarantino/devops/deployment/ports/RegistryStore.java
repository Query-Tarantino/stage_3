package org.ulpgc.tarantino.devops.deployment.ports;

import org.ulpgc.tarantino.devops.deployment.model.group.HostedRegistry;

import java.util.Optional;

/** Where the computer that keeps a group's registry stores it, {@code group.json} (SPEC §14.3). */
public interface RegistryStore {

    Optional<HostedRegistry> load();

    void save(HostedRegistry registry);
}
