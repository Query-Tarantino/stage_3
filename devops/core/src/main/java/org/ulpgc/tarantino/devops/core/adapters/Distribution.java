package org.ulpgc.tarantino.devops.core.adapters;

import org.ulpgc.tarantino.common.distribution.DistributionManifest;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;

import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The files this desktop service runs from: a package, with its {@code distribution.json}, or a clone of the
 * repository, read through git (SPEC §14.1).
 */
public final class Distribution {

    public static final String MANIFEST = DistributionManifest.FILE;
    private static final Duration GIT_TIMEOUT = Duration.ofSeconds(10);

    private final Path root;
    private final ProcessRunner processes;

    public Distribution(Path root, ProcessRunner processes) {
        this.root = root;
        this.processes = processes;
    }

    public Path root() {
        return root;
    }

    public Path cluster() {
        return root.resolve("cluster");
    }

    public Optional<DistributionManifest> manifest() {
        return DistributionManifest.in(root);
    }

    /** The commit of the images to deploy: the package's, or the clone's {@code HEAD}. */
    public String commit() {
        return manifest().map(DistributionManifest::commit).orElseGet(this::gitHead);
    }

    /** A package is clean when every file it lists still has its SHA-256 (SPEC §9 and §14.1). */
    public List<String> changedFiles(DistributionManifest manifest) {
        return manifest.changedFiles(root);
    }

    private String gitHead() {
        List<String> lines = new ArrayList<>();
        try {
            int exit = processes.run(List.of("git", "rev-parse", "HEAD"), root, GIT_TIMEOUT, lines::add);
            if (exit == 0 && !lines.isEmpty() && lines.getFirst().strip().matches("[0-9a-f]{40}")) {
                return lines.getFirst().strip();
            }
        } catch (UncheckedIOException noGit) {
            throw new IllegalStateException(root + " has no " + MANIFEST + " and git cannot read its commit", noGit);
        }
        throw new IllegalStateException(root + " has no " + MANIFEST + " and is not a clone of the repository");
    }
}
