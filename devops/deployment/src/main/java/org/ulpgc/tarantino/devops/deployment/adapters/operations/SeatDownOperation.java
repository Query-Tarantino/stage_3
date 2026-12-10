package org.ulpgc.tarantino.devops.deployment.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.ports.NodeEngine;

import java.util.List;

/**
 * {@code deployment.seat-down}: stops this computer's node with its data and then gives its seat back, as
 * {@code Dejar el puesto} asks (SPEC §14.3 and §14.7). The mirror stays.
 */
public final class SeatDownOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("deployment.seat-down");

    private final Enrollment enrollment;
    private final NodeEngine engine;

    public SeatDownOperation(Enrollment enrollment, NodeEngine engine) {
        this.enrollment = enrollment;
        this.engine = engine;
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
    public int run(List<String> arguments, OperationOutput output) {
        if (engine.hasEnvironment()) {
            output.line("Stopping this node and removing its data");
            int exit = engine.compose(List.of("down", "--volumes", "--remove-orphans"), output::line);
            if (exit != 0) {
                output.line("docker compose down exited with " + exit + ": the seat is kept");
                return exit;
            }
        }
        enrollment.release();
        output.line("The seat is free");
        return 0;
    }
}
