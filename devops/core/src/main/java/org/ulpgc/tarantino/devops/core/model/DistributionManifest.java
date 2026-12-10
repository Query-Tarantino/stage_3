package org.ulpgc.tarantino.devops.core.model;

import java.time.Instant;
import java.util.Map;

/** {@code distribution.json}: the version, the full commit, when it was built and the SHA-256 of every file (SPEC §14.1). */
public record DistributionManifest(String version, String commit, Instant builtAt, Map<String, String> files) {

    public DistributionManifest {
        if (commit == null || !commit.matches("[0-9a-f]{40}")) {
            throw new IllegalArgumentException("distribution.json needs the full 40-character commit: " + commit);
        }
        files = Map.copyOf(files);
    }
}
