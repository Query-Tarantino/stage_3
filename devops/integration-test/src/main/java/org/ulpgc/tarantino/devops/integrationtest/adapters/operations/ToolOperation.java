package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;

import java.util.List;
import java.util.Map;

/**
 * {@code integration-test.bench <tool> [<argument>…]} and {@code integration-test.checks [<argument>…]}, which replace
 * {@code cluster/bench.sh} and {@code cluster/checks.sh}: the tool in this JVM with the group's last deployment's
 * environment (SPEC §14.2, §14.8).
 */
public final class ToolOperation implements Operation {

    private static final int WRONG_USAGE = 2;

    private final OperationName name;
    private final String usage;
    private final int leastArguments;
    private final Tool tool;
    private final BenchTools tools;
    private final GroupDeployment group;

    private ToolOperation(String name, String usage, int leastArguments, Tool tool, BenchTools tools, GroupDeployment group) {
        this.name = OperationName.parse(name);
        this.usage = name + " " + usage;
        this.leastArguments = leastArguments;
        this.tool = tool;
        this.tools = tools;
        this.group = group;
    }

    public static ToolOperation bench(BenchTools tools, GroupDeployment group) {
        return new ToolOperation("integration-test.bench", "<tool> [<argument>…]: one bench tool against the group's deployment",
                1, BenchTools::bench, tools, group);
    }

    public static ToolOperation checks(BenchTools tools, GroupDeployment group) {
        return new ToolOperation("integration-test.checks", "[<argument>…]: the checks against the group's deployment",
                0, BenchTools::checks, tools, group);
    }

    @Override
    public OperationName name() {
        return name;
    }

    @Override
    public String usage() {
        return usage;
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) {
        if (arguments.size() < leastArguments) {
            output.line("Usage: " + usage);
            return WRONG_USAGE;
        }
        return tool.run(tools, arguments, group.environment(), output);
    }

    @FunctionalInterface
    private interface Tool {
        int run(BenchTools tools, List<String> arguments, Map<String, String> environment, OperationOutput output);
    }
}
