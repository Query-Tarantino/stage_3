package org.ulpgc.tarantino.devops.deployment.model.group;

/** The group a computer belongs to and where its registry is, kept so a restart recognises both (SPEC §14.3). */
public record Membership(String groupId, String name, RegistryAddress registry) {
}
