package org.ulpgc.tarantino.devops.deployment.model.group;

/**
 * The group a computer belongs to, where its registry is and the last copy of it, kept so a restarted computer
 * recognises its group and its seat while the registry's computer is down (SPEC §14.3).
 */
public record Membership(RegistryAddress registry, Group copy) {

    public String groupId() {
        return copy.groupId();
    }

    public Membership refreshed(Group current) {
        return new Membership(registry, current);
    }
}
