package org.ulpgc.tarantino.devops.deployment.model.group;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * A group's registry as its members see it: every change gives a new revision, which a compare-and-set checks
 * (SPEC §14.3). Group names are {@code A} and {@code B}.
 */
public record Group(String groupId, String name, long revision, String createdBy, List<Member> members) {

    public static final Set<String> NAMES = Set.of("A", "B");
    public static final int CAPACITY = Seat.values().length;

    public Group {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("A group is named A or B: " + name);
        }
        members = List.copyOf(members);
    }

    public static Group created(String groupId, String name, Member creator) {
        return new Group(groupId, name, 1, creator.machineId(), List.of(creator));
    }

    public Optional<Member> member(String machineId) {
        return members.stream().filter(member -> member.machineId().equals(machineId)).findFirst();
    }

    public Optional<Member> holder(Seat seat) {
        return members.stream().filter(member -> member.holds(seat)).findFirst();
    }

    public boolean full() {
        return members.size() >= CAPACITY;
    }

    public List<Seat> freeSeats() {
        return Arrays.stream(Seat.values()).filter(seat -> holder(seat).isEmpty()).toList();
    }

    /** The seats of the quorum (SPEC §14.3) that no member holds yet. */
    public List<Seat> missingQuorum() {
        return Seat.QUORUM.stream().filter(seat -> holder(seat).isEmpty()).toList();
    }

    public Group withMember(Member joined) {
        return new Group(groupId, name, revision + 1, createdBy, Stream.concat(members.stream(), Stream.of(joined)).toList());
    }

    public Group changing(String machineId, UnaryOperator<Member> change) {
        return new Group(groupId, name, revision + 1, createdBy,
                members.stream().map(member -> member.machineId().equals(machineId) ? change.apply(member) : member).toList());
    }
}
