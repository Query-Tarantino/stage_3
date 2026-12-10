package org.ulpgc.tarantino.devops.core.adapters;

import java.nio.file.Path;

/**
 * The folder that holds {@code cluster/} and {@code workload/}: the package's application folder, which the launcher
 * passes as {@code tarantino.distribution}, or the clone the service runs from (SPEC §14.1).
 */
public final class DistributionRoot {

    static final String PROPERTY = "tarantino.distribution";

    private DistributionRoot() {
    }

    public static Path current() {
        return Path.of(System.getProperty(PROPERTY, System.getProperty("user.dir"))).toAbsolutePath().normalize();
    }
}
