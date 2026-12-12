package org.ulpgc.tarantino.devops.deployment.ports;

import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.group.RegistryAddress;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;

import java.util.List;

/**
 * The peer API of the computer that keeps a group's registry (SPEC §14.4). A refusal is an
 * {@link org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException} with the registry as it is now;
 * an unreachable registry is an {@link java.io.UncheckedIOException}.
 */
public interface RegistryClient {

    Group offer(RegistryAddress registry);

    Group join(RegistryAddress registry, String groupId, LocalMachine machine);

    /** Claims {@code seat}, or gives back this computer's seat when it is null. */
    Group seat(RegistryAddress registry, String groupId, LocalMachine machine, Seat seat);

    Group design(RegistryAddress registry, String groupId, LocalMachine machine, String design);

    Group report(RegistryAddress registry, String groupId, LocalMachine machine, SeatState state, List<String> roles);
}
