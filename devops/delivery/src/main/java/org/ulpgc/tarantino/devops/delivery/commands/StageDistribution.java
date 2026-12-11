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

/** Stages the desktop jar, cluster configuration and workload for jpackage. */
public final class StageDistribution {

    private static final List<String> FOLDERS = List.of("cluster", "workload");
    private static final Set<String> LEFT_OUT = Set.of("cluster/inventory.env", "cluster/deployment.env");

    private final Path clone;

    public StageDistribution(Path clone) {
        this.clone = clone.toAbsolutePath().normalize();
    }

    public DistributionManifest stage(Path jar, Path output, String version, String commit, Instant builtAt) throws IOException {
        Path destination = output.toAbsolutePath().normalize();
        Files.createDirectories(destination);
        Files.copy(jar, destination.resolve(jar.getFileName()));
        for (String folder : FOLDERS) {
            for (Path file : files(clone.resolve(folder))) {
                Path copy = destination.resolve(relative(file));
                Files.createDirectories(copy.getParent());
                Files.copy(file, copy);
            }
        }
        DistributionManifest manifest = new DistributionManifest(version, commit, builtAt, digests(destination));
        Files.writeString(destination.resolve(DistributionManifest.FILE),
                TarantinoJson.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(manifest));
        return manifest;
    }

    private List<Path> files(Path folder) throws IOException {
        try (Stream<Path> walked = Files.walk(folder)) {
            return walked.filter(Files::isRegularFile)
                    .filter(file -> !LEFT_OUT.contains(relative(file)))
                    .filter(file -> !file.getFileName().toString().equals("CLAUDE.md"))
                    .sorted().toList();
        }
    }

    private String relative(Path file) {
        return clone.relativize(file).toString().replace('\\', '/');
    }

    private static Map<String, String> digests(Path root) throws IOException {
        try (Stream<Path> walked = Files.walk(root)) {
            Map<String, String> result = new TreeMap<>();
            walked.filter(Files::isRegularFile).forEach(file -> result.put(
                    root.relativize(file).toString().replace('\\', '/'), DistributionManifest.sha256(file)));
            return result;
        }
    }
}
