package org.ulpgc.tarantino.common.distribution;

import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code distribution.json} at the root of a package: its version, the commit it was built from and the SHA-256 of each
 * file it holds. A run launched from a package names that commit and is clean only while every file keeps its digest
 * (SPEC §9 and §14.8).
 */
public record DistributionManifest(String version, String commit, Instant builtAt, Map<String, String> files) {

    public static final String FILE = "distribution.json";
    private static final int BUFFER_BYTES = 64 * 1024;

    public DistributionManifest {
        if (commit == null || !commit.matches("[0-9a-f]{40}")) {
            throw new IllegalArgumentException(FILE + " needs the full 40-character commit: " + commit);
        }
        files = Map.copyOf(files);
    }

    /** The manifest of the package rooted there; empty for a clone of the repository. */
    public static Optional<DistributionManifest> in(Path root) {
        Path file = root.resolve(FILE);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(TarantinoJson.read(Files.readString(file), DistributionManifest.class));
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    /** The files of the package that are missing or no longer have their SHA-256, in order. */
    public List<String> changedFiles(Path root) {
        return files.entrySet().stream().filter(file -> !file.getValue().equals(sha256(root.resolve(file.getKey()))))
                .map(Map.Entry::getKey).sorted().toList();
    }

    /** The SHA-256 of a file in lowercase hexadecimal, or an empty text when it is not a file. */
    public static String sha256(Path file) {
        if (!Files.isRegularFile(file)) {
            return "";
        }
        try (InputStream input = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[BUFFER_BYTES];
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
}
