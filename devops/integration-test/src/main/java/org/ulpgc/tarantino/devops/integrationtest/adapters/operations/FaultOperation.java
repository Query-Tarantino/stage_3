package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.commands.FaultRun;
import org.ulpgc.tarantino.devops.integrationtest.model.fault.FaultScenario;
import org.ulpgc.tarantino.devops.integrationtest.model.fault.FaultScenarios;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * {@code integration-test.fault <scenario> <local|grid> [--dry-run | --run <n>]}, which replaces
 * {@code scripts/chaos/<scenario>.sh} (SPEC §8.3, §14.8): every run of the scenario, or only the one named.
 */
public final class FaultOperation implements Operation {

    public static final String NAME = "integration-test.fault";
    private static final String DRY_RUN = "--dry-run";
    private static final String RUN = "--run";
    private static final List<String> DESIGNS = List.of("local", "grid");
    private static final String POSITIVE = "[1-9][0-9]*";
    private static final int WRONG_USAGE = 2;

    private final FaultRun faults;

    public FaultOperation(FaultRun faults) {
        this.faults = faults;
    }

    @Override
    public OperationName name() {
        return OperationName.parse(NAME);
    }

    @Override
    public String usage() {
        String scenarios = FaultScenarios.ALL.stream().map(FaultScenario::name).collect(Collectors.joining("|"));
        return NAME + " <" + scenarios + "> <local|grid> [" + DRY_RUN + " | " + RUN + " <n>]: a fault scenario of SPEC 8.3 on the group";
    }

    @Override
    public boolean changesDeployment() {
        return true;
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        Optional<FaultScenario> scenario = arguments.size() < 2 ? Optional.empty() : FaultScenarios.named(arguments.getFirst());
        if (scenario.isEmpty() || !DESIGNS.contains(arguments.get(1))) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        String design = arguments.get(1);
        List<String> rest = arguments.subList(2, arguments.size());
        if (rest.equals(List.of(DRY_RUN))) {
            faults.plan(scenario.get(), design).forEach(output::line);
            return 0;
        }
        Optional<List<Integer>> repetitions = repetitions(scenario.get(), rest);
        if (repetitions.isEmpty()) {
            output.line("Usage: " + usage() + "; " + scenario.get().name() + " has runs 1 to " + scenario.get().runsPerDesign());
            return WRONG_USAGE;
        }
        List<String> command = new ArrayList<>(List.of(NAME));
        command.addAll(arguments);
        return faults.run(scenario.get(), design, repetitions.get(), command, output);
    }

    private static Optional<List<Integer>> repetitions(FaultScenario scenario, List<String> rest) {
        if (rest.isEmpty()) {
            return Optional.of(IntStream.rangeClosed(1, scenario.runsPerDesign()).boxed().toList());
        }
        if (rest.size() != 2 || !rest.getFirst().equals(RUN) || !rest.get(1).matches(POSITIVE)
                || Integer.parseInt(rest.get(1)) > scenario.runsPerDesign()) {
            return Optional.empty();
        }
        return Optional.of(List.of(Integer.parseInt(rest.get(1))));
    }
}
