package org.ulpgc.tarantino.devops.monitor.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.monitor.commands.ClusterStatus;

import java.util.List;

/** {@code monitor.status}, which replaces {@code cluster/status.sh} (SPEC §2.4, §14.8). */
public final class StatusOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("monitor.status");
    private static final int WRONG_USAGE = 2;

    private final Enrollment enrollment;
    private final ClusterStatus status;

    public StatusOperation(Enrollment enrollment, ClusterStatus status) {
        this.enrollment = enrollment;
        this.status = status;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + ": the processes of every node, the Hazelcast, MongoDB and Consul members and the workers";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        if (!arguments.isEmpty()) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        Group group = enrollment.refresh().orElseThrow(() -> new IllegalStateException("This computer has no group"));
        status.print(group, output);
        return 0;
    }
}
