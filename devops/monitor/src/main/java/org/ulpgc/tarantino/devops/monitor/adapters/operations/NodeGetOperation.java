package org.ulpgc.tarantino.devops.monitor.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.node.NodeAction;
import org.ulpgc.tarantino.devops.deployment.ports.NodeEngine;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * {@code monitor.node-get <process> <url>}: {@code curl -isS <url>} inside that process of this node, the request
 * {@code checks} sent over SSH with {@code docker compose exec} (SPEC §6.1, §14.7). Only a GET of an {@code http} URL.
 */
public final class NodeGetOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("monitor.node-get");
    private static final Pattern HTTP_URL = Pattern.compile("http://[A-Za-z0-9.\\-]+(:[0-9]{1,5})?(/[A-Za-z0-9._~/?=&%\\-]*)?");
    private static final String MAX_TIME_SECONDS = "30";
    private static final int WRONG_USAGE = 2;

    private final NodeEngine engine;
    private final Supplier<Optional<String>> node;

    public NodeGetOperation(NodeEngine engine, Supplier<Optional<String>> node) {
        this.engine = engine;
        this.node = node;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + " <process> <url>: a GET of that URL from inside that process of this node";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) {
        if (arguments.size() != 2 || !NodeAction.PROCESSES.contains(arguments.getFirst()) || !HTTP_URL.matcher(arguments.getLast()).matches()) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        if (node.get().isEmpty()) {
            output.line("This computer runs no node: " + NAME + " has no process to ask");
            return WRONG_USAGE;
        }
        return engine.compose(List.of("exec", "-T", arguments.getFirst(), "curl", "-isS", "--max-time", MAX_TIME_SECONDS, arguments.getLast()), output::line);
    }
}
