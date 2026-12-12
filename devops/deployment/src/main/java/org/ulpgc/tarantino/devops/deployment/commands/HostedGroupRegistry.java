package org.ulpgc.tarantino.devops.deployment.commands;

import org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException;
import org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException.Reason;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.HostedRegistry;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.deployment.ports.RegistryStore;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * The registry of the group this computer created. Every change is one compare-and-set under its lock: it reads the
 * current revision, checks the change against it and stores the next one, so of two computers that claim one seat
 * at once exactly one gets it (SPEC §14.3).
 */
public final class HostedGroupRegistry {

    private final RegistryStore store;

    public HostedGroupRegistry(RegistryStore store) {
        this.store = store;
    }

    public synchronized Optional<Group> group() {
        return store.load().map(HostedRegistry::group);
    }

    public synchronized Group create(String name, Member creator, String key) {
        Optional<HostedRegistry> hosted = store.load();
        if (hosted.isPresent()) {
            throw new EnrollmentException(Reason.ALREADY_IN_A_GROUP, "This computer already keeps group " + hosted.get().group().name(), hosted.get().group());
        }
        Group group = Group.created(UUID.randomUUID().toString(), name, creator);
        store.save(new HostedRegistry(group, Map.of(creator.machineId(), key)));
        return group;
    }

    /** Adds a computer, or recognises one that already joined and updates its address. */
    public synchronized Group join(String groupId, Member joining, String key) {
        HostedRegistry hosted = hosted(groupId);
        Group group = hosted.group();
        if (group.member(joining.machineId()).isPresent()) {
            authenticate(hosted, joining.machineId(), key);
            Member known = group.member(joining.machineId()).orElseThrow();
            return save(hosted, group.changing(joining.machineId(), member -> member.reported(known.seatState(), known.roles(), joining.address())
                    .atPeerPort(joining.peerPortOr(known.peerPort()))), Map.of());
        }
        if (group.full()) {
            throw new EnrollmentException(Reason.GROUP_FULL, "Group " + group.name() + " has its " + Group.CAPACITY + " computers", group);
        }
        return save(hosted, group.withMember(joining), Map.of(joining.machineId(), key));
    }

    public synchronized Group claim(String groupId, String machineId, String key, Seat seat) {
        HostedRegistry hosted = authenticated(groupId, machineId, key);
        Group group = hosted.group();
        Member claimant = group.member(machineId).orElseThrow();
        if (claimant.holds(seat)) {
            return group;
        }
        if (claimant.seat() != null) {
            throw new EnrollmentException(Reason.SEAT_TAKEN, "This computer already holds " + claimant.seat().id(), group);
        }
        Optional<Member> holder = group.holder(seat);
        if (holder.isPresent()) {
            throw new EnrollmentException(Reason.SEAT_TAKEN, seat.id() + " is held by " + holder.get().hostname(), group);
        }
        return save(hosted, group.changing(machineId, member -> member.seated(seat)), Map.of());
    }

    public synchronized Group release(String groupId, String machineId, String key) {
        return change(groupId, machineId, key, Member::unseated);
    }

    public synchronized Group report(String groupId, String machineId, String key, SeatState state, List<String> roles, String address) {
        return report(groupId, machineId, key, state, roles, address, 0);
    }

    public synchronized Group report(String groupId, String machineId, String key, SeatState state, List<String> roles,
                                     String address, int peerPort) {
        return change(groupId, machineId, key, member -> member.reported(state, roles, address)
                .atPeerPort(peerPort == 0 ? member.peerPort() : peerPort));
    }

    /** The design the group runs, written only by the member that holds {@code OPERATOR} (SPEC §14.4). */
    public synchronized Group design(String groupId, String machineId, String key, String design) {
        HostedRegistry hosted = authenticated(groupId, machineId, key);
        if (!hosted.group().holder(Seat.OPERATOR).map(Member::machineId).filter(machineId::equals).isPresent()) {
            throw new EnrollmentException(Reason.NOT_A_MEMBER, "Only the operator machine changes the design of group " + hosted.group().name(), hosted.group());
        }
        return save(hosted, hosted.group().withDesign(design), Map.of());
    }

    private Group change(String groupId, String machineId, String key, UnaryOperator<Member> change) {
        HostedRegistry hosted = authenticated(groupId, machineId, key);
        return save(hosted, hosted.group().changing(machineId, change), Map.of());
    }

    private HostedRegistry authenticated(String groupId, String machineId, String key) {
        HostedRegistry hosted = hosted(groupId);
        authenticate(hosted, machineId, key);
        return hosted;
    }

    private HostedRegistry hosted(String groupId) {
        return store.load().filter(hosted -> hosted.group().groupId().equals(groupId))
                .orElseThrow(() -> new EnrollmentException(Reason.NO_GROUP, "This computer does not keep group " + groupId, null));
    }

    private static void authenticate(HostedRegistry hosted, String machineId, String key) {
        if (!sameKey(key, hosted.keys().get(machineId))) {
            throw new EnrollmentException(Reason.NOT_A_MEMBER, "Not a member of group " + hosted.group().name(), hosted.group());
        }
    }

    /** Compares the whole of both keys whatever their first difference, so the answer's time tells nothing about the key. */
    private static boolean sameKey(String given, String kept) {
        return given != null && kept != null
                && MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), kept.getBytes(StandardCharsets.UTF_8));
    }

    private Group save(HostedRegistry hosted, Group next, Map<String, String> newKeys) {
        Map<String, String> keys = new HashMap<>(hosted.keys());
        keys.putAll(newKeys);
        store.save(new HostedRegistry(next, keys));
        return next;
    }
}
