package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.integrationtest.ports.LocalStack;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** {@code docker compose -f docker-compose.dev.yml} as the project {@code tarantino-local}, each call a list of arguments (SPEC §9, §14.2). */
public final class DockerLocalStack implements LocalStack {

    static final String PROJECT = "tarantino-local";
    private static final String COMPOSE_FILE = "docker-compose.dev.yml";
    private static final List<String> COMPOSE = List.of("docker", "compose", "-f", COMPOSE_FILE, "-p", PROJECT);
    private static final List<String> IN_STACK = List.of("run", "--rm", "-T", "--no-deps", "-e", "TARANTINO_PUBLIC_URL=http://gateway",
            "-e", "TARANTINO_OPERATIONAL_URL=http://gateway:8081");
    private static final Duration SHORT = Duration.ofMinutes(2);
    private static final Duration BUILD = Duration.ofMinutes(30);
    private static final Duration PHASE = Duration.ofHours(2);

    private final ProcessRunner processes;
    private final Path root;

    public DockerLocalStack(ProcessRunner processes, Path root) {
        this.processes = processes;
        this.root = root;
    }

    @Override
    public boolean fromSource() {
        return Files.isRegularFile(root.resolve(COMPOSE_FILE));
    }

    @Override
    public List<String> otherContainers() {
        List<String> names = new ArrayList<>();
        processes.run(List.of("docker", "ps", "--format", "{{.Names}}"), root, SHORT, names::add);
        return names.stream().map(String::strip).filter(name -> !name.isEmpty() && !name.startsWith(PROJECT + "-")).toList();
    }

    @Override
    public int build(OperationOutput output) {
        return compose(Map.of(), BUILD, output::line, "--profile", "tools", "build");
    }

    @Override
    public int freshStart(String design, int workerProcesses, OperationOutput output) {
        remove();
        return compose(Map.of("TARANTINO_INDEX_DESIGN", design, "TARANTINO_CANDIDATES", "mirror"), BUILD, output::line,
                "up", "-d", "--no-build", "--wait", "--wait-timeout", "300", "--scale", "worker=" + workerProcesses);
    }

    @Override
    public int bench(List<String> arguments, OperationOutput output) {
        return inStack("bench", arguments, output);
    }

    @Override
    public int checks(List<String> arguments, OperationOutput output) {
        return inStack("checks", arguments, output);
    }

    @Override
    public void logs(String service, Path file) {
        List<String> lines = new ArrayList<>();
        processes.run(Stream.concat(COMPOSE.stream(), Stream.of("logs", "--no-color", "--timestamps", service)).toList(), root, SHORT, lines::add);
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, lines);
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }

    @Override
    public void remove() {
        compose(Map.of(), SHORT, ignored -> {
        }, "--profile", "tools", "down", "-v");
    }

    private int inStack(String service, List<String> arguments, OperationOutput output) {
        return compose(Map.of(), PHASE, output::line, Stream.of(IN_STACK, List.of(service), arguments).flatMap(List::stream).toArray(String[]::new));
    }

    private int compose(Map<String, String> environment, Duration timeout, Consumer<String> lines, String... arguments) {
        return processes.run(Stream.concat(COMPOSE.stream(), Stream.of(arguments)).toList(), root, environment, timeout, lines);
    }
}
