package org.ulpgc.tarantino.devops.deployment.model.deploy;

/** A node of a deployment, {@code n1} to {@code n4}, and the address its peers reach it at (SPEC §2.4). */
public record NodeAddress(String node, String address) {
}
