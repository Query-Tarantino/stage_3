package org.ulpgc.tarantino.devops.integrationtest.model.benchmark;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The packs of the Benchmark page (SPEC §14.5): what each runs, as an operation of §14.8 and the arguments it always
 * passes, and whether it takes one design, any design or none.
 */
public enum BenchmarkPack {

    DESIGN_COMPARISON("design-comparison", "integration-test.design-comparison", List.of(), Designs.BOTH),
    COMPARISON("comparison", "integration-test.campaign", List.of("--only", "comparison"), Designs.BOTH),
    BEHAVIOUR("behaviour", "integration-test.campaign", List.of("--only", "behaviour"), Designs.ONE_OR_BOTH),
    FAULTS("faults", "integration-test.campaign", List.of("--only", "faults"), Designs.ONE_OR_BOTH),
    E2E("e2e", "integration-test.e2e", List.of(), Designs.ONE),
    SIX("six", "integration-test.campaign", List.of("--only", "six"), Designs.ONE_OR_BOTH);

    public static final List<String> DESIGNS = List.of("local", "grid");
    private static final String DESIGN_FLAG = "--design";
    private static final String DRY_RUN = "--dry-run";

    private final String id;
    private final String operation;
    private final List<String> fixedArguments;
    private final Designs designs;

    BenchmarkPack(String id, String operation, List<String> fixedArguments, Designs designs) {
        this.id = id;
        this.operation = operation;
        this.fixedArguments = fixedArguments;
        this.designs = designs;
    }

    /** How a pack takes its design: both always, one or both through {@code --design}, or exactly one as its argument. */
    private enum Designs { BOTH, ONE_OR_BOTH, ONE }

    public static Optional<BenchmarkPack> named(String id) {
        return Arrays.stream(values()).filter(pack -> pack.id.equals(id)).findFirst();
    }

    public String id() {
        return id;
    }

    public String operation() {
        return operation;
    }

    /** The operation's arguments for the person's ones, or why the pack refuses them. */
    public List<String> arguments(List<String> chosen, boolean dryRun) {
        if (designs == Designs.ONE && (chosen.size() != 1 || !DESIGNS.contains(chosen.getFirst()))) {
            throw new IllegalArgumentException("Pack " + id + " takes one design, local or grid");
        }
        if (designs == Designs.BOTH && chosen.contains(DESIGN_FLAG)) {
            throw new IllegalArgumentException("Pack " + id + " runs both designs");
        }
        List<String> arguments = new ArrayList<>(fixedArguments);
        arguments.addAll(chosen);
        if (dryRun && designs != Designs.ONE) {
            arguments.add(DRY_RUN);
        }
        return arguments;
    }

    /** The designs it would run with those arguments. */
    public List<String> designs(List<String> chosen) {
        if (designs == Designs.ONE) {
            return chosen.stream().limit(1).toList();
        }
        int flag = chosen.indexOf(DESIGN_FLAG);
        return flag >= 0 && flag + 1 < chosen.size() ? List.of(chosen.get(flag + 1)) : DESIGNS;
    }

    /** Whether its {@code --dry-run} is the operation's own; {@code e2e} has none, so its plan is its usage. */
    public boolean plansItself() {
        return designs != Designs.ONE;
    }
}
