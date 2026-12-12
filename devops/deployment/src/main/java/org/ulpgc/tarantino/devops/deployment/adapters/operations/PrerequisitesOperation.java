package org.ulpgc.tarantino.devops.deployment.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.commands.CheckPrerequisites;
import org.ulpgc.tarantino.devops.deployment.model.Prerequisite;

import java.util.List;
import java.util.function.BooleanSupplier;

/** {@code deployment.prerequisites}: prints each prerequisite and fails while one is unmet (SPEC §14.1). */
public final class PrerequisitesOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("deployment.prerequisites");
    private static final int UNMET = 1;

    private final CheckPrerequisites prerequisites;
    private final BooleanSupplier peerListening;

    public PrerequisitesOperation(CheckPrerequisites prerequisites, BooleanSupplier peerListening) {
        this.prerequisites = prerequisites;
        this.peerListening = peerListening;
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
    public int run(List<String> arguments, OperationOutput output) {
        List<Prerequisite> checked = prerequisites.check(peerListening.getAsBoolean());
        checked.forEach(prerequisite -> output.line((prerequisite.met() ? "OK    " : "UNMET ") + prerequisite.name() + " " + prerequisite.value()));
        return checked.stream().allMatch(Prerequisite::met) ? 0 : UNMET;
    }
}
