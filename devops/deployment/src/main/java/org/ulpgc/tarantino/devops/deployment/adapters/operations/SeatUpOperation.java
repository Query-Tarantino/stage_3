package org.ulpgc.tarantino.devops.deployment.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.commands.BringUpSeat;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;

import java.util.List;

/** {@code deployment.seat-up}: brings up this computer's seat and tells its group how it went (SPEC §14.3 and §14.7). */
public final class SeatUpOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("deployment.seat-up");
    private static final int FAILED = 1;

    private final Enrollment enrollment;
    private final BringUpSeat bringUp;

    public SeatUpOperation(Enrollment enrollment, BringUpSeat bringUp) {
        this.enrollment = enrollment;
        this.bringUp = bringUp;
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
        Group group = enrollment.refresh().orElseThrow(() -> new IllegalStateException("This computer has no group yet"));
        List<String> roles = group.member(enrollment.machine().machineId()).map(Member::roles).orElse(List.of());
        if (group.missingQuorum().isEmpty()) {
            enrollment.report(SeatState.PREPARING, roles);
        }
        SeatState reached = SeatState.FAILED;
        try {
            reached = bringUp.run(group, enrollment.machine().machineId(), output);
        } finally {
            enrollment.report(reached, roles);
        }
        return reached == SeatState.FAILED ? FAILED : 0;
    }
}
