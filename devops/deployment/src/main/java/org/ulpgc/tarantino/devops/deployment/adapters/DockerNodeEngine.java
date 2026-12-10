package org.ulpgc.tarantino.devops.deployment.adapters;

import org.ulpgc.tarantino.devops.core.adapters.EnvFiles;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DockerMode;
import org.ulpgc.tarantino.devops.deployment.ports.NodeEngine;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * {@code docker compose} run in {@code TARANTINO_HOME} with {@code cluster/compose.node.yml}, and on Docker Desktop
 * {@code cluster/compose.node.desktop.yml} as well (SPEC §14.4).
 */
public final class DockerNodeEngine implements NodeEngine {

    public static final String NODE_ENV = "node.env";
    public static final String MIRROR = "mirror";
    private static final Duration QUICK = Duration.ofSeconds(30);
    private static final Duration LONG = Duration.ofMinutes(20);
    private static final String DOCKER = "docker";

    private final ProcessRunner processes;
    private final Path home;
    private final Path cluster;
    private DockerMode mode;

    public DockerNodeEngine(ProcessRunner processes, Path home, Path cluster) {
        this.processes = processes;
        this.home = home;
        this.cluster = cluster;
    }

    @Override
    public synchronized DockerMode mode() {
        if (mode == null) {
            List<String> system = new ArrayList<>();
            processes.run(List.of(DOCKER, "info", "--format", "{{.OperatingSystem}}"), home, QUICK, system::add);
            mode = system.stream().anyMatch(line -> line.contains("Docker Desktop")) ? DockerMode.DESKTOP : DockerMode.ENGINE;
        }
        return mode;
    }

    @Override
    public void environment(Map<String, String> variables) {
        Map<String, String> written = new LinkedHashMap<>(variables);
        written.put("TARANTINO_NODE_ENV", portable(home.resolve(NODE_ENV)));
        written.put("TARANTINO_MIRROR_DIR", portable(home.resolve(MIRROR)));
        EnvFiles.write(home.resolve(NODE_ENV), written);
    }

    @Override
    public boolean hasEnvironment() {
        return Files.isRegularFile(home.resolve(NODE_ENV));
    }

    @Override
    public List<String> images(Consumer<String> lines) {
        List<String> images = new ArrayList<>();
        int exit = compose(List.of("config", "--images"), images::add);
        if (exit != 0) {
            images.forEach(lines);
            throw new IllegalStateException("docker compose cannot read the node's files");
        }
        return images.stream().map(String::strip).filter(image -> !image.isEmpty()).distinct().toList();
    }

    @Override
    public boolean present(String image) {
        return processes.run(List.of(DOCKER, "image", "inspect", "--format", "{{.Id}}", image), home, QUICK, line -> { }) == 0;
    }

    @Override
    public int pull(String image, Consumer<String> lines) {
        return processes.run(List.of(DOCKER, "pull", image), home, LONG, lines);
    }

    @Override
    public int compose(List<String> arguments, Consumer<String> lines) {
        List<String> files = mode() == DockerMode.DESKTOP
                ? List.of("-f", portable(cluster.resolve("compose.node.yml")), "-f", portable(cluster.resolve("compose.node.desktop.yml")))
                : List.of("-f", portable(cluster.resolve("compose.node.yml")));
        List<String> command = Stream.of(List.of(DOCKER, "compose", "--env-file", portable(home.resolve(NODE_ENV))), files, arguments)
                .flatMap(List::stream).toList();
        return processes.run(command, home, LONG, lines);
    }

    /** A path Compose reads on every system: Windows accepts forward slashes, and Compose's env files do not take backslashes. */
    private static String portable(Path path) {
        return path.toAbsolutePath().normalize().toString().replace('\\', '/');
    }
}
