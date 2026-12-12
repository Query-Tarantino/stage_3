package org.ulpgc.tarantino.devops.deployment.model.node;

import org.ulpgc.tarantino.devops.core.model.OperationName;

import java.util.List;

/**
 * One node operation of SPEC §14.7 that is a single {@code docker compose} command on this node: the verb its line
 * says, or null for none, the arguments, whether it acts on one process, which then goes last, whether a computer
 * without a node has nothing to do, as {@code cluster/teardown.sh} skipped a node without {@code node.env}, and whether
 * the seat is {@code STOPPED} once it succeeded (SPEC §14.3).
 */
public record NodeAction(OperationName name, String verb, List<String> composeArguments, boolean onProcess, boolean changesDeployment,
                         boolean doneWithoutNode, boolean stopsSeat) {

    /** The processes of a node, as {@code scripts/chaos/node.sh} named them (SPEC §8.3). */
    public static final List<String> PROCESSES = List.of("worker", "worker2", "control", "mongo", "consul", "gateway");

    public static final List<NodeAction> DEPLOYMENT = List.of(
            node("deployment.node-stop", "kill", "kill", "-s", "SIGKILL"),
            node("deployment.node-restore", "restore", "up", "-d"),
            node("deployment.node-pause", "pause", "pause"),
            node("deployment.node-resume", "resume", "unpause"),
            new NodeAction(OperationName.parse("deployment.node-teardown"), "teardown", List.of("--profile", "*", "down", "--volumes", "--remove-orphans"),
                    false, true, true, true),
            process("deployment.process-kill", "kill", "kill", "-s", "SIGKILL"),
            process("deployment.process-start", "start", "up", "-d", "--no-deps"));

    public NodeAction {
        composeArguments = List.copyOf(composeArguments);
    }

    /** An operation that only reads one process, and says no line of its own. */
    public static NodeAction reading(String name, String... arguments) {
        return new NodeAction(OperationName.parse(name), null, List.of(arguments), true, false, false, false);
    }

    /** An operation that only reads the whole node, and says no line of its own. */
    public static NodeAction readingNode(String name, String... arguments) {
        return new NodeAction(OperationName.parse(name), null, List.of(arguments), false, false, false, false);
    }

    private static NodeAction node(String name, String verb, String... arguments) {
        return new NodeAction(OperationName.parse(name), verb, List.of(arguments), false, true, false, false);
    }

    private static NodeAction process(String name, String verb, String... arguments) {
        return new NodeAction(OperationName.parse(name), verb, List.of(arguments), true, true, false, false);
    }
}
