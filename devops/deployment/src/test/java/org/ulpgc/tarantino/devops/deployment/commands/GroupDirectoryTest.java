package org.ulpgc.tarantino.devops.deployment.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.deployment.model.group.Announcement;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.RegistryAddress;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GroupDirectoryTest {

    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");

    private Instant now = NOW;
    private final GroupDirectory directory = new GroupDirectory(new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    });

    @Test
    void namesANewGroupBWhileAIsHeardAndAAgainOnceAIsForgotten() {
        directory.heard(announcement("A"));
        assertEquals(Optional.of("B"), directory.nameForNewGroup());

        now = NOW.plus(GroupDirectory.FORGET_AFTER).plus(Duration.ofSeconds(1));

        assertEquals(List.of(), directory.visible());
        assertEquals(Optional.of("A"), directory.nameForNewGroup());
    }

    @Test
    void offersNoNameWhileBothGroupsAreHeard() {
        directory.heard(announcement("B"));
        directory.heard(announcement("A"));

        assertEquals(List.of("A", "B"), directory.visible().stream().map(Announcement::name).toList());
        assertEquals(Optional.empty(), directory.nameForNewGroup());
    }

    private static Announcement announcement(String name) {
        Group group = Group.created(UUID.randomUUID().toString(), name, Member.joined("pc-" + name, "pc-" + name, "10.0.0.1", NOW));
        return Announcement.of(new RegistryAddress("10.0.0.1", 7071), group);
    }
}
