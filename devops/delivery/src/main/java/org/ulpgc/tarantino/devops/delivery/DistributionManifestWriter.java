package org.ulpgc.tarantino.devops.delivery;

import org.ulpgc.tarantino.common.distribution.DistributionManifest;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

/** Creates the checksum manifest at the root of a jpackage application image (SPEC §14.1). */
public final class DistributionManifestWriter {

    private DistributionManifestWriter() { }

    public static void main(String[] args) throws IOException {
        if (args.length != 3) {
            System.err.println("Usage: DistributionManifestWriter <package-root> <version> <40-character commit>");
            System.exit(2);
        }
        write(Path.of(args[0]), args[1], args[2]);
    }

    public static Path write(Path packageRoot, String version, String commit) throws IOException {
        Path root = packageRoot.toAbsolutePath().normalize();
        Map<String, String> checksums = new TreeMap<>();
        try (var files = Files.walk(root)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Path relative = root.relativize(file);
                if (!relative.toString().equals(DistributionManifest.FILE) && !isRuntime(relative)) {
                    checksums.put(relative.toString().replace('\\', '/'), DistributionManifest.sha256(file));
                }
            }
        }
        DistributionManifest manifest = new DistributionManifest(version, commit, Instant.now(), checksums);
        Path destination = root.resolve(DistributionManifest.FILE);
        Files.writeString(destination, TarantinoJson.write(manifest) + System.lineSeparator());
        return destination;
    }

    private static boolean isRuntime(Path relative) {
        for (Path part : relative) if (part.toString().equals("runtime")) return true;
        return false;
    }
}
