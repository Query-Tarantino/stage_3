package org.ulpgc.tarantino.devops.deployment.commands;

import org.ulpgc.tarantino.devops.deployment.model.group.Announcement;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** The groups heard on the LAN; one not heard for 10 s disappears (SPEC §14.3). */
public final class GroupDirectory {

    public static final Duration FORGET_AFTER = Duration.ofSeconds(10);

    private final Map<String, Heard> heard = new ConcurrentHashMap<>();
    private final Clock clock;

    public GroupDirectory(Clock clock) {
        this.clock = clock;
    }

    public void heard(Announcement announcement) {
        heard.put(announcement.groupId(), new Heard(announcement, clock.instant()));
    }

    public List<Announcement> visible() {
        Instant oldest = clock.instant().minus(FORGET_AFTER);
        heard.values().removeIf(entry -> entry.at().isBefore(oldest));
        return heard.values().stream().map(Heard::announcement).sorted(Comparator.comparing(Announcement::name)).toList();
    }

    /** The name a new group takes: {@code A}, or {@code B} while {@code A} is on the LAN; empty when both are. */
    public Optional<String> nameForNewGroup() {
        List<String> taken = visible().stream().map(Announcement::name).toList();
        return Group.NAMES.stream().sorted().filter(name -> !taken.contains(name)).findFirst();
    }

    private record Heard(Announcement announcement, Instant at) {
    }
}
