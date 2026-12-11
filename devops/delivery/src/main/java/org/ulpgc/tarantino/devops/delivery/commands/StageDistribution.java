package org.ulpgc.tarantino.devops.delivery.commands;

import org.ulpgc.tarantino.common.distribution.DistributionManifest;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * The input of {@code jpackage}: the desktop jar, {@code cluster/}, {@code workload/} and the {@code distribution.json}
 * that names the commit and the SHA-256 of each of those files (SPEC §14.1). What git ignores in {@code cluster/} and
 * the team's {@code CLAUDE.md} files stay out.
 */
public final class StageDistribution {

    public static final List<String> FOLDERS = List.of("cluster", "workload");
    private static final Set<String> LEFT_OUT = Set.of("cluster/inventory.env", "cluster/deployment.env");
    private static final String TEAM_NOTES = "CLAUDE.md";

    private final Path clone;

    public StageDistribution(Path clone) {
        this.clone = clone;
    }

    public DistributionManifest stage(Path jar, Path output, String version, String commit, Instant builtAt) throws IOException {
        Files.createDirectories(output);
        Files.copy(jar, output.resolve(jar.getFileName()));
        for (String folder : FOLDERS) {
            for (Path file : files(clone.resolve(folder))) {
                Path copy = output.resolve(relative(file));
                Files.createDirectories(copy.getParent());
                Files.copy(file, copy);
            }
        }
        DistributionManifest manifest = new DistributionManifest(version, commit, builtAt, digests(output));
        Files.writeString(output.resolve(DistributionManifest.FILE), TarantinoJson.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(manifest));
        return manifest;
    }

    private List<Path> files(Path folder) throws IOException {
        try (Stream<Path> walked = Files.walk(folder)) {
            return walked.filter(Files::isRegularFile).filter(file -> !LEFT_OUT.contains(relative(file)))
                    .filter(file -> !file.getFileName().toString().equals(TEAM_NOTES)).sorted().toList();
        }
    }

    private String relative(Path file) {
        return clone.relativize(file).toString().replace('\\', '/');
    }

    private static Map<String, String> digests(Path output) throws IOException {
        try (Stream<Path> walked = Files.walk(output)) {
            Map<String, String> digests = new TreeMap<>();
            walked.filter(Files::isRegularFile).forEach(file -> digests.put(output.relativize(file).toString().replace('\\', '/'), DistributionManifest.sha256(file)));
            return digests;
        }
    }
}
