package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.commands.ComparisonBlock;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.BlockSettings;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.ComparisonExperiment;
import org.ulpgc.tarantino.devops.integrationtest.model.comparison.ComparisonExperiments;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code integration-test.<experiment> [--dry-run] [--repetition <n>]} for {@code design-comparison},
 * {@code grid-backups}, {@code doc-replicas} and {@code index-batch}, which replace their scripts (SPEC §9, §14.8).
 */
public final class ComparisonOperation implements Operation {

    private static final String AREA = "integration-test.";
    private static final String DRY_RUN = "--dry-run";
    private static final String REPETITION = "--repetition";
    private static final String DESIGNS = "TARANTINO_DESIGNS";
    private static final String CONFIGURATIONS = "TARANTINO_CONFIGURATIONS";
    private static final String SPACES = "\\s+";
    private static final int WRONG_USAGE = 2;

    private final String experiment;
    private final ComparisonBlock block;
    private final Map<String, String> environment;

    private ComparisonOperation(String experiment, ComparisonBlock block, Map<String, String> environment) {
        this.experiment = experiment;
        this.block = block;
        this.environment = Map.copyOf(environment);
    }

    /** One operation per experiment of block comparison that deploys the group. */
    public static List<Operation> all(ComparisonBlock block, Map<String, String> environment) {
        return ComparisonExperiments.NAMES.stream().<Operation>map(name -> new ComparisonOperation(name, block, environment)).toList();
    }

    @Override
    public OperationName name() {
        return OperationName.parse(AREA + experiment);
    }

    @Override
    public String usage() {
        return name() + " [" + DRY_RUN + "] [" + REPETITION + " <n>]: experiment " + experiment + " of block comparison on the group";
    }

    @Override
    public boolean changesDeployment() {
        return true;
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        Optional<Flags> flags = Flags.of(arguments);
        if (flags.isEmpty()) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        ComparisonExperiment chosen;
        BlockSettings settings;
        try {
            chosen = ComparisonExperiments.named(experiment, list(DESIGNS, ComparisonExperiments.DESIGNS),
                    list(CONFIGURATIONS, ComparisonExperiments.DEFAULT_CONFIGURATIONS)).orElseThrow();
            settings = BlockSettings.of(environment, flags.get().repetition());
        } catch (IllegalArgumentException refused) {
            output.line(refused.getMessage());
            return WRONG_USAGE;
        }
        if (flags.get().dryRun()) {
            block.plan(chosen, settings).forEach(output::line);
            return 0;
        }
        List<String> command = new ArrayList<>(List.of(name().toString()));
        command.addAll(arguments);
        return block.run(chosen, settings, command, output);
    }

    private List<String> list(String variable, List<String> defaults) {
        return Optional.ofNullable(environment.get(variable)).map(String::strip).filter(value -> !value.isEmpty())
                .map(value -> Arrays.asList(value.split(SPACES))).orElse(defaults);
    }

    private record Flags(boolean dryRun, Optional<String> repetition) {

        static Optional<Flags> of(List<String> arguments) {
            boolean dryRun = false;
            Optional<String> repetition = Optional.empty();
            for (int index = 0; index < arguments.size(); index++) {
                if (arguments.get(index).equals(DRY_RUN)) {
                    dryRun = true;
                } else if (arguments.get(index).equals(REPETITION) && index + 1 < arguments.size()) {
                    repetition = Optional.of(arguments.get(++index));
                } else {
                    return Optional.empty();
                }
            }
            return Optional.of(new Flags(dryRun, repetition));
        }
    }
}
