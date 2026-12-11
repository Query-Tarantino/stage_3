package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.NodeJob;
import org.ulpgc.tarantino.devops.integrationtest.ports.Recording;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * A group whose steps are written down in order; its deployment ends with {@code deployExit}, and a node operation
 * prints what {@link #printed} holds for {@code "<operation> <seat>"} and fails where {@link #failing} names it.
 */
public final class ScriptedGroup implements GroupDeployment {

    static final String OPERATIONAL_URL = "http://n1:8081";
    static final String PUBLIC_URL = "http://n1:80";

    public final Map<String, List<String>> printed = new HashMap<>();
    public final Set<String> failing = new HashSet<>();
    public int nodeSeats = 6;
    private final List<String> steps;
    private final int deployExit;

    public ScriptedGroup(List<String> steps, int deployExit) {
        this.steps = steps;
        this.deployExit = deployExit;
    }

    @Override
    public int deploy(DeploymentChoice choice, OperationOutput output) {
        steps.add("deploy " + choice.design() + " " + choice.configuration() + " " + new TreeMap<>(choice.variants()));
        return deployExit;
    }

    @Override
    public int teardown(OperationOutput output) {
        steps.add("teardown");
        return 0;
    }

    @Override
    public Map<String, String> environment(DeploymentChoice choice) {
        return Map.of("TARANTINO_OPERATIONAL_URL", OPERATIONAL_URL, "TARANTINO_PUBLIC_URL", PUBLIC_URL, "TARANTINO_FAULT_SECONDS", "0");
    }

    @Override
    public Map<String, String> environment() {
        return Map.of();
    }

    @Override
    public Optional<String> nodeAddress(String seat) {
        return Integer.parseInt(seat.substring(1)) <= nodeSeats ? Optional.of("10.0.0." + seat.substring(1)) : Optional.empty();
    }

    @Override
    public List<String> loadGateways() {
        return List.of("http://n1:80", "http://n2:80");
    }

    @Override
    public int onNodes(List<String> seats, String operation, List<String> arguments, OperationOutput output) {
        steps.add(String.join(" ", Stream.of(List.of(operation), seats, arguments).flatMap(List::stream).toList()));
        seats.forEach(seat -> printed.getOrDefault(operation + " " + seat, List.of()).forEach(output::line));
        return (int) seats.stream().filter(seat -> failing.contains(operation + " " + seat)).count();
    }

    @Override
    public NodeJob startOnNode(String seat, String operation, List<String> arguments, OperationOutput output) {
        steps.add(String.join(" ", Stream.of(List.of("start", operation, seat), arguments).flatMap(List::stream).toList()));
        return new NodeJob() {
            @Override
            public boolean awaitEnd(Duration timeout) {
                return true;
            }

            @Override
            public void stop() {
                steps.add("stop " + operation + " " + seat);
            }
        };
    }

    @Override
    public Recording record(Path runDirectory) {
        steps.add("record");
        return () -> {
            steps.add("stop recording");
            return 0;
        };
    }

    @Override
    public int collect(Path runDirectory, Optional<String> trial, OperationOutput output) {
        steps.add(trial.map(name -> "collect " + name).orElse("collect"));
        return 0;
    }
}
