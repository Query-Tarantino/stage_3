package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.commands.GroupExperiment;
import org.ulpgc.tarantino.devops.integrationtest.commands.SingleDeployment;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * {@code integration-test.<experiment> <local|grid> [<argument>…] [--dry-run]} for an experiment that deploys the group
 * once, which replaces its script (SPEC §9, §14.8).
 */
public final class GroupExperimentOperation implements Operation {

    private static final String AREA = "integration-test.";
    private static final String DRY_RUN = "--dry-run";
    private static final List<String> DESIGNS = List.of("local", "grid");
    private static final int WRONG_USAGE = 2;
    private static final int REFUSED = 1;

    private final String experiment;
    private final List<String> parameters;
    private final Function<List<String>, GroupExperiment> experiments;
    private final SingleDeployment runner;

    /** {@code parameters} name the arguments after the design, which {@code experiments} turns into the experiment. */
    public GroupExperimentOperation(String experiment, List<String> parameters, Function<List<String>, GroupExperiment> experiments,
                                    SingleDeployment runner) {
        this.experiment = experiment;
        this.parameters = List.copyOf(parameters);
        this.experiments = experiments;
        this.runner = runner;
    }

    @Override
    public OperationName name() {
        return OperationName.parse(AREA + experiment);
    }

    @Override
    public String usage() {
        String named = parameters.stream().map(parameter -> " <" + parameter + ">").reduce("", String::concat);
        return name() + " <local|grid>" + named + " [" + DRY_RUN + "]: experiment " + experiment + " on the group";
    }

    @Override
    public boolean changesDeployment() {
        return true;
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        boolean dryRun = !arguments.isEmpty() && arguments.getLast().equals(DRY_RUN);
        List<String> given = dryRun ? arguments.subList(0, arguments.size() - 1) : arguments;
        if (given.size() != 1 + parameters.size() || !DESIGNS.contains(given.getFirst())) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        String design = given.getFirst();
        GroupExperiment chosen;
        try {
            chosen = experiments.apply(given.subList(1, given.size()));
        } catch (IllegalArgumentException refused) {
            output.line(experiment + ": " + refused.getMessage());
            return REFUSED;
        }
        if (dryRun) {
            chosen.plan(design).forEach(output::line);
            return 0;
        }
        List<String> command = new ArrayList<>(List.of(name().toString()));
        command.addAll(arguments);
        return runner.run(chosen, design, command, output);
    }
}
