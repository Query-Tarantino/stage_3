package org.ulpgc.tarantino.devops.deployment.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.node.NodeAction;
import org.ulpgc.tarantino.devops.deployment.ports.NodeEngine;

import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * A node operation of SPEC §14.7 run on this computer's node: it says {@code <verb> <node> at <instant>}, or
 * {@code <verb> <process> on <node> at <instant>}, as the chaos scripts did for the fault timelines (§8.3), then runs
 * its {@code docker compose} command.
 */
public final class NodeComposeOperation implements Operation {

    private static final int WRONG_USAGE = 2;
    private static final DateTimeFormatter INSTANT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final NodeAction action;
    private final NodeEngine engine;
    private final Supplier<Optional<String>> node;
    private final Clock clock;
    private final Runnable stopped;

    public NodeComposeOperation(NodeAction action, NodeEngine engine, Supplier<Optional<String>> node, Clock clock) {
        this(action, engine, node, clock, () -> {});
    }

    public NodeComposeOperation(NodeAction action, NodeEngine engine, Supplier<Optional<String>> node, Clock clock, Runnable stopped) {
        this.stopped = stopped;
        this.action = action;
        this.engine = engine;
        this.node = node;
        this.clock = clock;
    }

    @Override
    public OperationName name() {
        return action.name();
    }

    @Override
    public String usage() {
        return action.name() + (action.onProcess() ? " <" + String.join("|", NodeAction.PROCESSES) + ">" : "");
    }

    @Override
    public boolean changesDeployment() {
        return action.changesDeployment();
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) {
        Optional<String> thisNode = node.get();
        if (thisNode.isEmpty() || !engine.hasEnvironment()) {
            output.line("This computer runs no node: " + action.name() + " has nothing to act on");
            if (thisNode.isPresent() && action.doneWithoutNode()) stopped.run();
            return action.doneWithoutNode() ? 0 : WRONG_USAGE;
        }
        if (arguments.size() != (action.onProcess() ? 1 : 0) || action.onProcess() && !NodeAction.PROCESSES.contains(arguments.getFirst())) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        if (action.verb() != null) {
            String target = action.onProcess() ? arguments.getFirst() + " on " + thisNode.get() : thisNode.get();
            output.line(action.verb() + " " + target + " at " + INSTANT.format(clock.instant()));
        }
        int result = engine.compose(Stream.concat(action.composeArguments().stream(), arguments.stream()).toList(), output::line);
        if (result == 0 && action.doneWithoutNode()) stopped.run();
        return result;
    }
}
