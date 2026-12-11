package org.ulpgc.tarantino.devops.deployment.ports;

import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;

import java.util.Optional;

/** The last choice {@code deployment.deploy} brought up, persisted in the desktop service's deployment record (SPEC §14.7). */
public interface DeploymentRecord {

    void keep(DeploymentChoice choice);

    Optional<DeploymentChoice> last();
}
