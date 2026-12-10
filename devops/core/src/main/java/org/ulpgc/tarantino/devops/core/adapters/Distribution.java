package org.ulpgc.tarantino.devops.core.adapters;

import org.ulpgc.tarantino.devops.core.model.DistributionManifest;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The files this desktop service runs from: a package, with its {@code distribution.json}, or a clone of the
 * repository, read through git (SPEC §14.1).
 */
public final class Distribution {

    public static final String MANIFEST = "distribution.json";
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
        return AtomicFiles.readJson(root.resolve(MANIFEST), DistributionManifest.class);
    }

    /** The commit of the images to deploy: the package's, or the clone's {@code HEAD}. */
    public String commit() {
        return manifest().map(DistributionManifest::commit).orElseGet(this::gitHead);
    }

    /** A package is clean when every file it lists still has its SHA-256 (SPEC §9 and §14.1). */
    public List<String> changedFiles(DistributionManifest manifest) {
        return manifest.files().entrySet().stream().filter(file -> !file.getValue().equals(sha256(root.resolve(file.getKey()))))
                .map(Map.Entry::getKey).sorted().toList();
    }

    public static String sha256(Path file) {
        if (!Files.isRegularFile(file)) {
            return "";
        }
        try (InputStream input = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            for (int read = input.read(buffer); read >= 0; read = input.read(buffer)) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        } catch (NoSuchAlgorithmException noSha256) {
            throw new IllegalStateException(noSha256);
        }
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
