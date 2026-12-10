package org.ulpgc.tarantino.devops.integrationtest.adapters;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.integrationtest.model.recovery.ContainerState;
import org.ulpgc.tarantino.devops.integrationtest.ports.DevStack;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.Spliterators;
import java.util.stream.StreamSupport;

/** The development stack through {@code docker} and {@code docker compose}, each a list of arguments (SPEC §8.2, §14.2). */
public final class DockerDevStack implements DevStack {

    private static final List<String> COMPOSE = List.of("docker", "compose", "-f", "docker-compose.dev.yml", "--env-file", "scripts/recovery/recovery.env");
    private static final List<String> BENCH_ENVIRONMENT = List.of("-e", "TARANTINO_PUBLIC_URL=http://gateway",
            "-e", "TARANTINO_OPERATIONAL_URL=http://control:7004", "-e", "TARANTINO_WORKLOAD=workload");
    private static final String LEADER = "print(db.cluster_state.findOne({_id: 'control-leader'}).holder.replace(/^control-/, ''))";
    private static final String COMPOSE_LABELS = "com.docker.compose.";
    private static final Duration SHORT = Duration.ofMinutes(2);
    private static final Duration LONG = Duration.ofMinutes(30);
    private static final Duration BENCH = Duration.ofHours(1);

    private final ProcessRunner processes;
    private final Path root;
    private final Map<String, String> environment;
    private final Consumer<String> lines;

    public DockerDevStack(ProcessRunner processes, Path root, Map<String, String> environment, Consumer<String> lines) {
        this.processes = processes;
        this.root = root;
        this.environment = new HashMap<>(environment);
        this.lines = lines;
    }

    @Override
    public void seedFromMirror() {
        environment.put("TARANTINO_CANDIDATES", "mirror");
    }

    @Override
    public void buildBench() {
        compose(Map.of(), LONG, "build", "bench");
    }

    @Override
    public void freshStart(Map<String, String> variables, int workers, int controls) {
        compose(Map.of(), SHORT, "--profile", "*", "down", "-v");
        compose(variables, LONG, "up", "-d", "--build", "--scale", "worker=" + workers, "--scale", "control=" + controls);
    }

    @Override
    public void startMissing(int workers, int controls) {
        compose(Map.of(), LONG, "up", "-d", "--no-recreate", "--scale", "worker=" + workers, "--scale", "control=" + controls);
    }

    @Override
    public List<String> workers(boolean stoppedToo) {
        return stoppedToo ? compose(Map.of(), SHORT, "ps", "--all", "--quiet", "worker") : compose(Map.of(), SHORT, "ps", "--quiet", "worker");
    }

    @Override
    public Optional<ContainerState> state(String container) {
        return inspect(container).map(found -> new ContainerState(found.path("Id").asText(), found.path("State").path("Status").asText(),
                found.path("State").path("ExitCode").asInt(), found.path("State").path("Health").path("Status").asText(""),
                found.path("State").path("FinishedAt").asText()));
    }

    @Override
    public void docker(String verb, String container) {
        run(List.of("docker", verb, container), Map.of(), SHORT);
    }

    @Override
    public void service(String verb, String service) {
        compose(Map.of(), SHORT, verb, service);
    }

    @Override
    public String controlLeader() {
        return compose(Map.of(), SHORT, "exec", "-T", "mongo", "mongosh", "--quiet", "tarantino", "--eval", LEADER).getLast().strip();
    }

    @Override
    public int bench(List<String> arguments) {
        List<String> command = new ArrayList<>(COMPOSE);
        command.addAll(List.of("run", "--rm", "-T"));
        command.addAll(BENCH_ENVIRONMENT);
        command.add("bench");
        command.addAll(arguments);
        return processes.run(command, root, environment, BENCH, lines);
    }

    @Override
    public void restartWithoutCrashPoint(String container, Path crashedLog) {
        JsonNode crashed = inspect(container).orElseThrow(() -> new IllegalStateException("No container " + container));
        writeLog(List.of("docker", "logs", "--timestamps", container), crashedLog);
        String name = crashed.path("Name").asText().replaceFirst("^/", "");
        Path variables = temporary(StreamSupport.stream(crashed.path("Config").path("Env").spliterator(), false).map(JsonNode::asText)
                .map(variable -> variable.startsWith("TARANTINO_CRASH_AT=") ? "TARANTINO_CRASH_AT=" : variable).toList());
        Path labels = temporary(StreamSupport.stream(Spliterators.spliteratorUnknownSize(crashed.path("Config").path("Labels").fields(), 0), false).filter(label -> label.getKey().startsWith(COMPOSE_LABELS))
                .map(label -> label.getKey() + "=" + label.getValue().asText()).toList());
        String network = crashed.path("NetworkSettings").path("Networks").fieldNames().next();
        run(List.of("docker", "rename", container, name + "-crashed"), Map.of(), SHORT);
        run(List.of("docker", "run", "--detach", "--name", name, "--hostname", crashed.path("Config").path("Hostname").asText(),
                "--network", network, "--network-alias", "worker", "--volumes-from", container, "--env-file", variables.toString(),
                "--label-file", labels.toString(), crashed.path("Config").path("Image").asText()), Map.of(), SHORT);
        run(List.of("docker", "rm", container), Map.of(), SHORT);
    }

    @Override
    public void saveLogs(Path directory) {
        List<String> services = new ArrayList<>();
        List<String> listing = new ArrayList<>(COMPOSE);
        listing.addAll(List.of("config", "--services"));
        processes.run(listing, root, environment, SHORT, services::add);
        services.forEach(service -> {
            List<String> command = new ArrayList<>(COMPOSE);
            command.addAll(List.of("logs", "--no-color", "--timestamps", service));
            writeLog(command, directory.resolve(service + ".log"));
        });
    }

    private Optional<JsonNode> inspect(String container) {
        List<String> output = new ArrayList<>();
        if (processes.run(List.of("docker", "inspect", container), root, environment, SHORT, output::add) != 0) {
            return Optional.empty();
        }
        return Optional.of(TarantinoJson.read(String.join("\n", output), JsonNode.class).path(0));
    }

    private List<String> compose(Map<String, String> variables, Duration timeout, String... arguments) {
        List<String> command = new ArrayList<>(COMPOSE);
        command.addAll(List.of(arguments));
        return run(command, variables, timeout);
    }

    private List<String> run(List<String> command, Map<String, String> variables, Duration timeout) {
        Map<String, String> merged = new HashMap<>(environment);
        merged.putAll(variables);
        List<String> output = new ArrayList<>();
        int exit = processes.run(command, root, merged, timeout, line -> {
            output.add(line);
            lines.accept(line);
        });
        if (exit != 0) {
            throw new IllegalStateException(String.join(" ", command) + " exited with " + exit);
        }
        return output;
    }

    private void writeLog(List<String> command, Path file) {
        List<String> output = new ArrayList<>();
        processes.run(command, root, environment, SHORT, output::add);
        try {
            Files.write(file, output);
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }

    private static Path temporary(List<String> lines) {
        try {
            Path file = Files.createTempFile("tarantino-", ".env");
            file.toFile().deleteOnExit();
            return Files.write(file, lines);
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }
}
