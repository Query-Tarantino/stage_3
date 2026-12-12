package org.ulpgc.tarantino.devops.deployment.model.group;

import java.util.Map;

/** The registry as the computer that keeps it stores it: the group and each member's key, which never leaves it (SPEC §14.3). */
public record HostedRegistry(Group group, Map<String, String> keys) {

    public HostedRegistry {
        keys = Map.copyOf(keys);
    }
}
