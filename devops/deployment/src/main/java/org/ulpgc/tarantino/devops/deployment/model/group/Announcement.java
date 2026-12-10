package org.ulpgc.tarantino.devops.deployment.model.group;

import java.util.List;

/** What a desktop service with a group broadcasts every 2 s on the LAN, so the others can offer to join it (SPEC §14.3). */
public record Announcement(String groupId, String name, String registry, List<Member> members, List<Seat> seats) {

    public Announcement {
        members = List.copyOf(members);
        seats = List.copyOf(seats);
    }

    public static Announcement of(RegistryAddress registry, Group group) {
        return new Announcement(group.groupId(), group.name(), registry.code(group.groupId()), group.members(), group.freeSeats());
    }

    public boolean full() {
        return members.size() >= Group.CAPACITY;
    }
}
