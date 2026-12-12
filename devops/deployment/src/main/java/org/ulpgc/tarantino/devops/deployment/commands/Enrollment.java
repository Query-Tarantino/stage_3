package org.ulpgc.tarantino.devops.deployment.commands;

import org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException;
import org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException.Reason;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Membership;
import org.ulpgc.tarantino.devops.deployment.model.group.RegistryAddress;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.deployment.ports.MachineStore;
import org.ulpgc.tarantino.devops.deployment.ports.RegistryClient;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * This computer's side of its group: creating one, joining one by its code, and claiming, giving back and reporting
 * its seat. A change goes to the registry this computer keeps, or to the peer API of the computer that keeps it
 * (SPEC §14.3).
 */
public final class Enrollment {

    private static final Logger LOGGER = LoggerFactory.getLogger(Enrollment.class);

    private final LocalMachine machine;
    private final int peerPort;
    private final MachineStore machines;
    private final HostedGroupRegistry hosted;
    private final RegistryClient remote;
    private final Clock clock;

    public Enrollment(LocalMachine machine, int peerPort, MachineStore machines, HostedGroupRegistry hosted, RegistryClient remote, Clock clock) {
        this.machine = new LocalMachine(machine.identity(), machine.hostname(), machine.address(), peerPort);
        this.peerPort = peerPort;
        this.machines = machines;
        this.hosted = hosted;
        this.remote = remote;
        this.clock = clock;
    }

    public LocalMachine machine() {
        return machine;
    }

    public Optional<Membership> membership() {
        return machines.membership();
    }

    public synchronized Group create(String name) {
        refuseSecondGroup(null);
        Group group = hosted.create(name, machine.asMember(clock.instant()), machine.key());
        return remember(new RegistryAddress(machine.address(), peerPort), group);
    }

    public synchronized Group join(String code) {
        RegistryAddress.Join join = RegistryAddress.parse(code, peerPort);
        String groupId = join.groupId() != null ? join.groupId() : remote.offer(join.registry()).groupId();
        refuseSecondGroup(groupId);
        return remember(join.registry(), remote.join(join.registry(), groupId, machine));
    }

    public synchronized Group claim(Seat seat) {
        return change(registry -> registry.claim(groupId(), machine.machineId(), machine.key(), seat),
                (address, groupId) -> remote.seat(address, groupId, machine, seat));
    }

    public synchronized Group release() {
        return change(registry -> registry.release(groupId(), machine.machineId(), machine.key()),
                (address, groupId) -> remote.seat(address, groupId, machine, null));
    }

    public synchronized Group design(String design) {
        return change(registry -> registry.design(groupId(), machine.machineId(), machine.key(), design),
                (address, groupId) -> remote.design(address, groupId, machine, design));
    }

    public synchronized Group report(SeatState state, List<String> roles) {
        return change(registry -> registry.report(groupId(), machine.machineId(), machine.key(), state, roles, machine.address(), peerPort),
                (address, groupId) -> remote.report(address, groupId, machine, state, roles));
    }

    /** The group as its registry has it now, or the last copy while the registry cannot be reached. */
    /**
     * Whether a request from this address comes from the group's operator machine: its {@code OPERATOR} seat in this
     * computer's copy of the registry, read again when it differs (SPEC §14.4).
     */
    public boolean fromOperator(String groupId, String address) {
        Predicate<Optional<Group>> operatorAt = group -> group.filter(found -> found.groupId().equals(groupId))
                .flatMap(found -> found.holder(Seat.OPERATOR)).map(Member::address).filter(address::equals).isPresent();
        return operatorAt.test(membership().map(Membership::copy)) || operatorAt.test(refresh());
    }

    public synchronized Optional<Group> refresh() {
        return membership().map(membership -> {
            try {
                Group current = keepsRegistry(membership) ? hosted.group().orElseThrow() : remote.offer(membership.registry());
                if (!membership.groupId().equals(current.groupId())) {
                    LOGGER.warn(
                            "Registry {} returned group {} instead of {}", membership.registry(), current.groupId(), membership.groupId());
                    return membership.copy();
                }
                return remember(membership.registry(), current);
            } catch (UncheckedIOException | EnrollmentException registryDown) {
                return membership.copy();
            }
        });
    }

    private Group change(Function<HostedGroupRegistry, Group> local, RemoteChange other) {
        Membership membership = membership().orElseThrow(() -> new EnrollmentException(Reason.NO_GROUP, "This computer has no group yet", null));
        try {
            Group current = keepsRegistry(membership) ? local.apply(hosted) : other.apply(membership.registry(), membership.groupId());
            return remember(membership.registry(), current);
        } catch (EnrollmentException refused) {
            Optional.ofNullable(refused.current()).filter(group -> membership.groupId().equals(group.groupId())).ifPresent(current -> remember(membership.registry(), current));
            throw refused;
        }
    }

    private boolean keepsRegistry(Membership membership) {
        return hosted.group().map(Group::groupId).filter(membership.groupId()::equals).isPresent();
    }

    private String groupId() {
        return membership().orElseThrow().groupId();
    }

    private void refuseSecondGroup(String joining) {
        membership().filter(membership -> !membership.groupId().equals(joining)).ifPresent(membership -> {
            throw new EnrollmentException(Reason.ALREADY_IN_A_GROUP, "This computer already belongs to group " + membership.copy().name(), membership.copy());
        });
    }

    private Group remember(RegistryAddress registry, Group current) {
        machines.save(new Membership(registry, current));
        return current;
    }

    @FunctionalInterface
    private interface RemoteChange {
        Group apply(RegistryAddress registry, String groupId);
    }
}
