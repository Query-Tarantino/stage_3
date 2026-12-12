package org.ulpgc.tarantino.devops.deployment.model.deploy;

/** How a node runs its containers, recorded for every node of a run: Docker Engine with host networking, or Docker Desktop (SPEC §14.4). */
public enum DockerMode {
    ENGINE,
    DESKTOP
}
