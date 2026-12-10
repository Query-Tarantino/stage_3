package org.ulpgc.tarantino.devops.deployment.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.commands.DeployGroup;

import java.util.List;

/** {@code deployment.teardown}, which replaces {@code cluster/teardown.sh} (SPEC §14.7 and §14.8). */
public final class TeardownOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("deployment.teardown");
    private static final int WRONG_USAGE = 2;

    private final DeployGroup deploy;

    public TeardownOperation(DeployGroup deploy) {
        this.deploy = deploy;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME.toString();
    }

    @Override
    public boolean changesDeployment() {
        return true;
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        if (!arguments.isEmpty()) {
            output.line("Usage: " + usage() + ": stops every process of every node and deletes its data, but not the mirror or the images");
            return WRONG_USAGE;
        }
        return deploy.teardown(output);
    }
}
