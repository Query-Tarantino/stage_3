package org.ulpgc.tarantino.devops.deployment.adapters;

import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.deployment.ports.DockerCli;

import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Asks the {@code docker} command, with its arguments as a list (SPEC §14.2 and §14.4). */
public final class DockerProcessCli implements DockerCli {

    static final String DOCKER = "docker";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final int SUCCESS = 0;

    private final ProcessRunner processes;
    private final Path directory;

    public DockerProcessCli(ProcessRunner processes, Path directory) {
        this.processes = processes;
        this.directory = directory;
    }

    @Override
    public Optional<String> clientVersion() {
        return firstLine(List.of(DOCKER, "version", "--format", "{{.Client.Version}}"));
    }

    @Override
    public Optional<String> serverVersion() {
        return firstLine(List.of(DOCKER, "version", "--format", "{{.Server.Version}}"));
    }

    @Override
    public Optional<String> composeVersion() {
        return firstLine(List.of(DOCKER, "compose", "version", "--short"));
    }

    private Optional<String> firstLine(List<String> command) {
        List<String> lines = new ArrayList<>();
        try {
            int code = processes.run(command, directory, TIMEOUT, lines::add);
            return code == SUCCESS && !lines.isEmpty() && !lines.getFirst().isBlank() ? Optional.of(lines.getFirst().strip()) : Optional.empty();
        } catch (UncheckedIOException noDocker) {
            return Optional.empty();
        }
    }
}
