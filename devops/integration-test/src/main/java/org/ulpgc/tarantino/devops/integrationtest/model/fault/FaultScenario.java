package org.ulpgc.tarantino.devops.integrationtest.model.fault;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A row of SPEC §8.3 as its script declared it: the nodes it stops at once and how, what they host, whether it is within
 * the declared tolerance, its runs per design, and its expected behaviour and bounds in each design.
 */
public record FaultScenario(String name, String configuration, List<String> stoppedNodes, FailureKind kind, Optional<String> stoppedProcess,
                            String hosted, String withinTolerance, int runsPerDesign, Map<String, String> behaviour, Map<String, String> bounds) {

    public FaultScenario {
        stoppedNodes = List.copyOf(stoppedNodes);
        behaviour = Map.copyOf(behaviour);
        bounds = Map.copyOf(bounds);
    }

    /** {@code yes} or {@code no}, the first word of the declared tolerance, as {@code bench fault start} takes it. */
    public String toleranceWord() {
        return withinTolerance.split(",")[0];
    }

    /** As {@code print_scenario_row} said it. */
    public String row() {
        String stopped = stoppedProcess.map(process -> "the " + process + " process of " + String.join(" ", stoppedNodes))
                .orElse(String.join(" ", stoppedNodes));
        return "Scenario: " + name + " at " + configuration + "; stops " + stopped + " at the same instant, failure kind " + kind.label()
                + "; they host " + hosted + "; within the declared tolerance: " + withinTolerance + "; runs per design: " + runsPerDesign;
    }

    /** The arguments of the fault or restore operation on each stopped node: the process, or none. */
    public List<String> operationArguments() {
        return stoppedProcess.map(List::of).orElse(List.of());
    }
}
