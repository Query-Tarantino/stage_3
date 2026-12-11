package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.integrationtest.commands.EndToEnd;

import java.util.List;

/** {@code integration-test.e2e <local|grid>}, which replaces {@code cluster/e2e.sh} (SPEC §2.4, §14.8). */
public final class EndToEndOperation implements Operation {

    public static final OperationName NAME = OperationName.parse(EndToEnd.OPERATION);
    private static final int WRONG_USAGE = 2;

    private final EndToEnd endToEnd;

    public EndToEndOperation(EndToEnd endToEnd) {
        this.endToEnd = endToEnd;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + " <local|grid>: deploy the design at " + EndToEnd.CONFIGURATION + " on the group's nodes and check that it all works end to end";
    }

    @Override
    public boolean changesDeployment() {
        return true;
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        if (arguments.size() != 1 || !Group.DESIGNS.contains(arguments.getFirst())) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        return endToEnd.run(arguments.getFirst(), output);
    }
}
