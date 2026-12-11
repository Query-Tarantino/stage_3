package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.bench.Bench;
import org.ulpgc.tarantino.bench.network.LabNodes;
import org.ulpgc.tarantino.checks.Main;
import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.ulpgc.tarantino.devops.core.adapters.ToolConsole;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;

import java.util.List;
import java.util.Optional;
import java.util.Map;

/** {@code bench} and {@code checks} from their jars on this JVM's class path, each call with its own environment and printing into its job's log (SPEC §14.2). */
public final class InProcessBench implements BenchTools {

    private final Optional<LabNodes> nodes;

    /** With no nodes of a group: the development stack's tools. */
    public InProcessBench() {
        this.nodes = Optional.empty();
    }

    public InProcessBench(LabNodes nodes) {
        this.nodes = Optional.of(nodes);
    }

    @Override
    public int bench(List<String> arguments, Map<String, String> environment, OperationOutput output) {
        return ToolConsole.into(output, () -> LabScope.with(nodes, () -> ToolEnvironment.with(environment, () -> Bench.run(arguments))));
    }

    @Override
    public int checks(List<String> arguments, Map<String, String> environment, OperationOutput output) {
        return ToolConsole.into(output, () -> LabScope.with(nodes, () -> ToolEnvironment.with(environment, () -> Main.run(arguments, environment))));
    }
}
