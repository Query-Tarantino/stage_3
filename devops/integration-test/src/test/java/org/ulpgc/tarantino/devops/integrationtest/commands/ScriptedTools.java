package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * bench and checks written down as steps, without the arguments under {@code root}; a call fails when one of its
 * arguments is in {@code failing}.
 */
final class ScriptedTools implements BenchTools {

    private final List<String> steps;
    private final Set<String> failing;
    private final Path root;

    ScriptedTools(List<String> steps, Set<String> failing, Path root) {
        this.steps = steps;
        this.failing = failing;
        this.root = root;
    }

    @Override
    public int bench(List<String> arguments, Map<String, String> environment, OperationOutput output) {
        return step("bench", arguments);
    }

    @Override
    public int checks(List<String> arguments, Map<String, String> environment, OperationOutput output) {
        return step("checks", arguments);
    }

    private int step(String tool, List<String> arguments) {
        List<String> shown = arguments.stream().filter(argument -> !argument.contains(root.getFileName().toString())).toList();
        steps.add(String.join(" ", Stream.concat(Stream.of(tool), shown.stream()).toList()));
        return arguments.stream().anyMatch(failing::contains) ? 1 : 0;
    }
}
