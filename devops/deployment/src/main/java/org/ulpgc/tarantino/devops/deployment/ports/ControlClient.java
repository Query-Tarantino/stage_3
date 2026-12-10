package org.ulpgc.tarantino.devops.deployment.ports;

import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterRoles;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterWorker;

import java.util.List;

/**
 * The group's {@code control} through its gateways' operational port (SPEC §6.5). An unreachable one is an
 * {@link java.io.UncheckedIOException}.
 */
public interface ControlClient {

    ClusterRoles roles(List<String> gateways, String mongoUri);

    List<ClusterWorker> workers(List<String> gateways);

    ClusterWorker assign(List<String> gateways, String workerId, List<String> roles);
}
