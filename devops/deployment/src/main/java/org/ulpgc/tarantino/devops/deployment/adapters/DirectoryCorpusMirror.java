package org.ulpgc.tarantino.devops.deployment.adapters;

import org.ulpgc.tarantino.common.distribution.DistributionManifest;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.deployment.ports.CorpusMirror;
import org.ulpgc.tarantino.devops.deployment.ports.NodeEngine;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * {@code TARANTINO_HOME/mirror}, filled from the corpus image with {@code docker cp} and checked in Java as
 * {@code cluster/corpus/check-mirror.sh} checks the lab's (SPEC §2.4 and §14.4).
 */
public final class DirectoryCorpusMirror implements CorpusMirror {

    private static final int SHOWN = 20;
    private static final String CORPUS = "/corpus/.";
    private static final Duration COPY = Duration.ofMinutes(20);
    private static final String DOCKER = "docker";

    private final Path mirror;
    private final Path checksums;
    private final String image;
    private final NodeEngine engine;
    private final ProcessRunner processes;

    public DirectoryCorpusMirror(Path mirror, Path checksums, String image, NodeEngine engine, ProcessRunner processes) {
        this.mirror = mirror;
        this.checksums = checksums;
        this.image = image;
        this.engine = engine;
        this.processes = processes;
    }

    @Override
    public List<String> problems() {
        Map<String, String> listed = listed();
        List<String> differing = listed.entrySet().parallelStream()
                .filter(book -> !book.getValue().equals(DistributionManifest.sha256(mirror.resolve(book.getKey()).resolve("pg" + book.getKey() + ".txt"))))
                .map(Map.Entry::getKey).sorted(Comparator.comparingInt(Integer::parseInt)).toList();
        List<String> unlisted = books().stream().filter(book -> !listed.containsKey(book)).sorted().toList();
        List<String> problems = new ArrayList<>();
        if (!differing.isEmpty()) {
            problems.add(differing.size() + " books differ from " + checksums.getFileName() + " or are missing, such as: " + shown(differing));
        }
        if (!unlisted.isEmpty()) {
            problems.add(unlisted.size() + " books are in the mirror but not in " + checksums.getFileName() + ", such as: " + shown(unlisted));
        }
        return problems;
    }

    @Override
    public int fill(Consumer<String> lines) {
        if (!engine.present(image) && engine.pull(image, lines) != 0) {
            lines.accept("Cannot pull " + image);
            return 1;
        }
        String container = "tarantino-corpus-" + UUID.randomUUID();
        Path parent = mirror.toAbsolutePath().getParent();
        if (processes.run(List.of(DOCKER, "create", "--name", container, image), parent, COPY, lines) != 0) {
            return 1;
        }
        try {
            empty();
            return processes.run(List.of(DOCKER, "cp", container + ":" + CORPUS, mirror.toAbsolutePath().toString()), parent, COPY, lines);
        } finally {
            processes.run(List.of(DOCKER, "rm", container), parent, COPY, line -> { });
        }
    }

    private Map<String, String> listed() {
        try (Stream<String> lines = Files.lines(checksums)) {
            return lines.map(String::strip).filter(line -> line.matches("[1-9][0-9]* [0-9a-f]{64}"))
                    .map(line -> line.split(" ")).collect(Collectors.toMap(fields -> fields[0], fields -> fields[1]));
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private List<String> books() {
        if (!Files.isDirectory(mirror)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(mirror)) {
            return entries.filter(Files::isDirectory).map(entry -> entry.getFileName().toString()).filter(name -> name.matches("[1-9][0-9]*")).toList();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private void empty() {
        try {
            Files.createDirectories(mirror);
            try (Stream<Path> tree = Files.walk(mirror)) {
                tree.sorted(Comparator.reverseOrder()).filter(path -> !path.equals(mirror)).forEach(DirectoryCorpusMirror::delete);
            }
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private static void delete(Path path) {
        try {
            Files.delete(path);
        } catch (IOException undeletable) {
            throw new UncheckedIOException(undeletable);
        }
    }

    private static String shown(List<String> books) {
        return books.stream().limit(SHOWN).collect(Collectors.joining(" "));
    }
}
