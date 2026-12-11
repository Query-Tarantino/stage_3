package org.ulpgc.tarantino.devops.integrationtest.commands;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** The files of {@code workload/} the experiments wait on (SPEC §9). */
final class WorkloadFiles {

    static final String CORPUS_SHA = "workload/corpus.sha256";

    private WorkloadFiles() {
    }

    /** The books a list or checksum file names: its lines with a digit, as {@code grep -c '[0-9]'} counted them. */
    static int books(Path file) {
        try (var lines = Files.lines(file)) {
            return (int) lines.filter(line -> line.chars().anyMatch(Character::isDigit)).count();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }
}
