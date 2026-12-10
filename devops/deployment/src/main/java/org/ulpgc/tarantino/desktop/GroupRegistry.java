package org.ulpgc.tarantino.desktop;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class GroupRegistry {
    public static final List<String> SEATS = List.of("operator", "n1", "n2", "n3", "n4");
    public static final List<String> ROLES = List.of("crawler", "indexer", "query");

    public record Member(UUID id, String name, String host, String seat, List<String> roles) {}
    public record Group(UUID id, String label, List<Member> members) {
        public Optional<Member> seat(String seat) {
            return members.stream().filter(m -> seat.equals(m.seat())).findFirst();
        }
    }
    public record Registry(Group group, String invitation, Map<UUID,String> keys) {}
    private final Path file;
    private Registry current;

    public GroupRegistry(Path directory) throws IOException {
        file = directory.resolve("group.json");
        if (Files.exists(file)) current = StateFiles.read(file, Registry.class);
    }

    public synchronized Group group() {
        return current == null ? null : current.group();
    }

    public synchronized String invitation() {
        return current == null ? null : current.invitation();
    }

    public synchronized Group create(String label, Member founder, String key) throws IOException {
        if (current != null) {
            if (current.group().label().equals(label) && key.equals(current.keys().get(founder.id()))) return group();
            throw new IllegalStateException("This machine already hosts a group");
        }
        if (!Set.of("A", "B").contains(label)) throw new IllegalArgumentException("Expected group A or B");
        Group group = new Group(UUID.randomUUID(), label, List.of(founder));
        return write(new Registry(group, UUID.randomUUID().toString(), Map.of(founder.id(), key)));
    }

    public synchronized Group join(UUID groupId, String invitation, Member machine, String key) throws IOException {
        requireGroup(groupId);
        if (!current.invitation().equals(invitation)) throw new SecurityException("Invalid invitation");
        if (current.keys().containsKey(machine.id())) {
            authenticate(machine.id(), key);
            return group();
        }
        if (group().members().size() == SEATS.size()) throw new IllegalStateException("Group is full");
        List<Member> members = new ArrayList<>(group().members());
        members.add(new Member(machine.id(), machine.name(), machine.host(), null, List.of()));
        Map<UUID,String> keys = new HashMap<>(current.keys());
        keys.put(machine.id(), key);
        return write(new Registry(new Group(groupId, group().label(), List.copyOf(members)), invitation, Map.copyOf(keys)));
    }

    public synchronized Group assign(UUID groupId, UUID id, String key, String seat, List<String> roles) throws IOException {
        requireGroup(groupId);
        authenticate(id, key);
        if (!SEATS.contains(seat) || !ROLES.containsAll(roles) || new HashSet<>(roles).size() != roles.size()
                || ("operator".equals(seat) && !roles.isEmpty())) throw new IllegalArgumentException("Invalid assignment");
        Member previous = group().members().stream().filter(m -> m.id().equals(id)).findFirst().orElseThrow();
        if (previous.seat() != null && !previous.seat().equals(seat)) throw new IllegalStateException("Machine already has a seat");
        if (group().seat(seat).filter(m -> !m.id().equals(id)).isPresent()) throw new IllegalStateException("Seat already occupied");
        List<Member> members = group().members().stream().map(m -> m.id().equals(id)
                ? new Member(id, m.name(), m.host(), seat, List.copyOf(roles)) : m).toList();
        return write(new Registry(new Group(groupId, group().label(), members), current.invitation(), current.keys()));
    }

    private void requireGroup(UUID groupId) {
        if (current == null || !group().id().equals(groupId)) throw new IllegalStateException("Group no longer available");
    }

    private void authenticate(UUID id, String key) {
        if (key == null || !key.equals(current.keys().get(id))) throw new SecurityException("Invalid member key");
    }

    private Group write(Registry next) throws IOException {
        StateFiles.save(file, next);
        current = next;
        return next.group();
    }
}
