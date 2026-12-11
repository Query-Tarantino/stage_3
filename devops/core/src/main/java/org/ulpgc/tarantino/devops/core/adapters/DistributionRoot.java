package org.ulpgc.tarantino.devops.core.adapters;

import java.net.URISyntaxException;
import java.nio.file.Files;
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
        String configured = System.getProperty(PROPERTY);
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured).toAbsolutePath().normalize();
        }
        Path workingDirectory = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        if (containsDistribution(workingDirectory)) {
            return workingDirectory;
        }
        Path code = codeLocation();
        while (code != null) {
            if (containsDistribution(code)) {
                return code;
            }
            code = code.getParent();
        }
        return workingDirectory;
    }

    private static boolean containsDistribution(Path directory) {
        return Files.isDirectory(directory.resolve("cluster")) && Files.isDirectory(directory.resolve("workload"));
    }

    private static Path codeLocation() {
        try {
            Path location = Path.of(DistributionRoot.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .toAbsolutePath().normalize();
            return Files.isDirectory(location) ? location : location.getParent();
        } catch (URISyntaxException | NullPointerException unavailable) {
            return null;
        }
    }
}
