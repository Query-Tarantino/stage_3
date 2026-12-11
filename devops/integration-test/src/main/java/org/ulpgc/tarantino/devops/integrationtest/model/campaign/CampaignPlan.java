package org.ulpgc.tarantino.devops.integrationtest.model.campaign;

import org.ulpgc.tarantino.devops.integrationtest.model.fault.FaultScenarios;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The steps of the campaign's four blocks and the refusals of its filters, as {@code scripts/bench/all.sh} planned them
 * (SPEC §9), each step an operation of SPEC §14.8 instead of a script.
 */
public final class CampaignPlan {

    public static final List<Integer> OFFICIAL_REPETITIONS = List.of(3, 5);
    public static final int SIX_NODES = 6;
    public static final String CUTS = "C1-cold-restart; P1-worker-process; F1p-one-node-paused; doc-replicas; W2P4; index-batch; the 64-client phase; the second and third runs of F2-two-nodes; the second and third repetitions of routing-trace; search phases of 10 s of warmup and 30 s of measurement";
    public static final String COURSE_CLIENT = "course-client";
    private static final String AREA = "integration-test.";
    private static final String FAULT = "integration-test.fault";
    private static final List<String> COMPARISON = List.of("design-comparison", "grid-backups");
    private static final List<String> BEHAVIOUR = List.of("index-freshness", "routing-trace", "role-rotation");
    private static final List<String> FAULTS = List.of("F1-one-node", "F2-two-nodes", "L1-majority-loss");
    private static final String SIX_SCENARIO = "F3-three-nodes";
    /** The scenarios whose runs {@code bench fault-summary} reads, as {@code fault_runs} listed them. */
    public static final List<String> SUMMARISED_SCENARIOS = Stream.concat(FAULTS.stream(), Stream.of(SIX_SCENARIO)).toList();
    private static final String JAR_PLACEHOLDER = "<path to load-test.jar>";

    private CampaignPlan() {
    }

    /** The selected steps, in order; block {@code six} is skipped when it was not asked for and the group has fewer nodes. */
    public static List<CampaignStep> steps(CampaignSelection selection, int repetitions, int nodes) {
        return selection.blocks().stream().flatMap(block -> {
            if (block.equals("six") && selection.block().isEmpty() && nodes < SIX_NODES) {
                return Stream.of(new CampaignStep.Skipped("six: the group has " + nodes + " nodes, not " + SIX_NODES));
            }
            return block(block, repetitions, selection.courseClient()).stream().filter(step -> selected(step, selection));
        }).toList();
    }

    /** What {@code filter_refusals} said of the flags against those steps. */
    public static List<String> filterRefusals(CampaignSelection selection, List<CampaignStep> steps) {
        List<String> refusals = new ArrayList<>();
        List<String> blocks = selection.blocks();
        if (selection.design().isPresent() && blocks.contains("comparison")) {
            refusals.add("--design narrows blocks behaviour, faults and six: each script of block comparison runs both designs");
        }
        if (!selection.scripts().isEmpty() && (blocks.contains("faults") || blocks.contains("six"))) {
            refusals.add("--script cannot narrow blocks faults and six, whose bench fault-summary reads every run of the block");
        }
        selection.scripts().stream().filter(script -> steps.stream().noneMatch(step -> step.script().equals(script)))
                .forEach(script -> refusals.add("--script " + script + " names no step of the selected blocks"));
        if (steps.isEmpty()) {
            refusals.add("the filters leave no step to run");
        }
        return refusals;
    }

    private static List<CampaignStep> block(String block, int repetitions, Optional<String> courseClient) {
        return switch (block) {
            case "comparison" -> IntStream.rangeClosed(1, repetitions).boxed().flatMap(repetition -> COMPARISON.stream()
                    .<CampaignStep>map(script -> operation(script, List.of("--repetition", String.valueOf(repetition)), Optional.empty()))).toList();
            case "behaviour" -> CampaignSelection.DESIGNS.stream().flatMap(design -> Stream.concat(
                    BEHAVIOUR.stream().map(script -> operation(script, List.of(design), Optional.of(design))),
                    Stream.of(operation(COURSE_CLIENT, List.of(design, courseClient.orElse(JAR_PLACEHOLDER)), Optional.of(design))))).toList();
            case "faults" -> faults(FAULTS, false);
            default -> faults(List.of(SIX_SCENARIO), true);
        };
    }

    private static List<CampaignStep> faults(List<String> scenarios, boolean everyCommit) {
        Stream<CampaignStep> runs = scenarios.stream().flatMap(scenario -> IntStream
                .rangeClosed(1, FaultScenarios.named(scenario).orElseThrow().runsPerDesign()).boxed()
                .flatMap(run -> CampaignSelection.DESIGNS.stream().map(design -> new CampaignStep.Operation(FAULT,
                        List.of(scenario, design, "--run", String.valueOf(run)), scenario, Optional.of(design)))));
        Stream<CampaignStep> summaries = CampaignSelection.DESIGNS.stream().map(design -> new CampaignStep.FaultSummary(design, everyCommit));
        return Stream.concat(runs, summaries).toList();
    }

    private static CampaignStep operation(String script, List<String> arguments, Optional<String> design) {
        return new CampaignStep.Operation(AREA + script, arguments, script, design);
    }

    private static boolean selected(CampaignStep step, CampaignSelection selection) {
        boolean ofTheDesign = selection.design().isEmpty() || step.design().isEmpty() || step.design().equals(selection.design());
        boolean ofTheScripts = selection.scripts().isEmpty() || selection.scripts().contains(step.script());
        return ofTheDesign && ofTheScripts;
    }
}
