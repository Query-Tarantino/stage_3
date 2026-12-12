package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.commands.LocalComparison;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.BlockSettings;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.LocalComparisonPlan;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** {@code integration-test.local-comparison [--repetition <n>] [--dry-run]}, which replaces {@code scripts/bench/local-comparison.sh} (SPEC §9). */
public final class LocalComparisonOperation implements Operation {

    public static final String NAME = "integration-test." + LocalComparisonPlan.NAME;
    private static final int WRONG_USAGE = 2;

    private final LocalComparison comparison;
    private final Map<String, String> environment;

    public LocalComparisonOperation(LocalComparison comparison, Map<String, String> environment) {
        this.comparison = comparison;
        this.environment = Map.copyOf(environment);
    }

    @Override
    public OperationName name() {
        return OperationName.parse(NAME);
    }

    @Override
    public String usage() {
        return NAME + " [--repetition <n>] [--dry-run]: the designs compared on this computer, with 1 to 4 worker processes";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        boolean dryRun = arguments.contains("--dry-run");
        List<String> rest = arguments.stream().filter(argument -> !argument.equals("--dry-run")).toList();
        Optional<String> repetition = rest.size() == 2 && rest.getFirst().equals("--repetition") ? Optional.of(rest.getLast()) : Optional.empty();
        if (!rest.isEmpty() && repetition.isEmpty()) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        LocalComparisonPlan plan;
        try {
            plan = LocalComparisonPlan.of(environment, BlockSettings.of(environment, repetition));
        } catch (IllegalArgumentException wrong) {
            output.line(wrong.getMessage());
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        List<String> command = new ArrayList<>(List.of(NAME));
        command.addAll(arguments);
        return comparison.run(plan, dryRun, command, environment, output);
    }
}
