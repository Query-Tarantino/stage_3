package org.ulpgc.tarantino.devops.deployment.ports;

import java.util.Optional;

/** What this computer offers, read with Java and not with host tools (SPEC §14.1 and §14.7). */
public interface HostFacts {

    long totalMemoryBytes();

    long freeDiskBytes();

    Optional<String> lanAddress();
}
