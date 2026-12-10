package org.ulpgc.tarantino.devops.deployment.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.commands.DeployGroup;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;

import java.util.List;

/** {@code deployment.deploy <design> <configuration>}, which replaces {@code cluster/deploy.sh} (SPEC §14.7 and §14.8). */
public final class DeployOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("deployment.deploy");
    private static final int WRONG_USAGE = 2;

    private final DeployGroup deploy;

    public DeployOperation(DeployGroup deploy) {
        this.deploy = deploy;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + " <local|grid> <configuration>";
    }

    @Override
    public boolean changesDeployment() {
        return true;
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        if (arguments.size() != 2 || !Group.DESIGNS.contains(arguments.getFirst())) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        return deploy.deploy(new DeploymentChoice(arguments.get(0), arguments.get(1)), output);
    }
}
