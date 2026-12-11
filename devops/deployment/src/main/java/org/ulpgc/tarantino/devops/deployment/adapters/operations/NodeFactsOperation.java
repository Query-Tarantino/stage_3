package org.ulpgc.tarantino.devops.deployment.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.adapters.LocalNodeFacts;

import java.util.List;

/** {@code deployment.node-facts}: this computer's facts as one JSON line, which replaces {@code cluster/node-facts.sh} (SPEC §14.7). */
public final class NodeFactsOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("deployment.node-facts");
    private static final int WRONG_USAGE = 2;

    private final LocalNodeFacts facts;

    public NodeFactsOperation(LocalNodeFacts facts) {
        this.facts = facts;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + ": CPU, cores, RAM, disk, OS, Docker and the containers of this computer, as one JSON line";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) {
        if (!arguments.isEmpty()) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        output.line(facts.describe());
        return 0;
    }
}
