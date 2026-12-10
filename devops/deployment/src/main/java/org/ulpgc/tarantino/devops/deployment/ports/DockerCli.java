package org.ulpgc.tarantino.devops.deployment.ports;

import java.util.Optional;

/** The Docker of this computer, through its own client (SPEC §14.4). */
public interface DockerCli {

    /** The client's version, or empty when there is no {@code docker} command. */
    Optional<String> clientVersion();

    /** The daemon's version, or empty when it does not answer. */
    Optional<String> serverVersion();

    /** The version of Compose v2, or empty without it. */
    Optional<String> composeVersion();
}
