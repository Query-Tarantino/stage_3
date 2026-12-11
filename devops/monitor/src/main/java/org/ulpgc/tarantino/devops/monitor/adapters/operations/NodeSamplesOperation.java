package org.ulpgc.tarantino.devops.monitor.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.monitor.ports.SampleStreams;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** {@code monitor.node-samples <containers|host>}: one stream of this node's resources until the operator machine stops it (SPEC §14.7). */
public final class NodeSamplesOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("monitor.node-samples");
    public static final String CONTAINERS = "containers";
    public static final String HOST = "host";
    private static final int WRONG_USAGE = 2;

    private final SampleStreams streams;
    private final Supplier<Optional<String>> node;

    public NodeSamplesOperation(SampleStreams streams, Supplier<Optional<String>> node) {
        this.streams = streams;
        this.node = node;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + " <" + CONTAINERS + "|" + HOST + ">: this node's containers or host, one sample a second, until stopped";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) {
        if (node.get().isEmpty()) {
            output.line("This computer runs no node: " + NAME + " has nothing to record");
            return WRONG_USAGE;
        }
        if (arguments.equals(List.of(CONTAINERS))) {
            return streams.containers(output::line);
        }
        if (arguments.equals(List.of(HOST))) {
            return streams.host(output::line);
        }
        output.line("Usage: " + usage());
        return WRONG_USAGE;
    }
}
