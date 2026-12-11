package org.ulpgc.tarantino.devops.integrationtest.model.fault;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaultScenariosTest {

    @Test
    void declaresTheSevenRowsOfTheScriptsWithTheirRunsPerDesign() {
        assertEquals(List.of("F1-one-node 3", "F1p-one-node-paused 1", "F2-two-nodes 1", "F3-three-nodes 2", "L1-majority-loss 1", "C1-cold-restart 1",
                "P1-worker-process 1"), FaultScenarios.ALL.stream().map(scenario -> scenario.name() + " " + scenario.runsPerDesign()).toList());
        assertTrue(FaultScenarios.ALL.stream().allMatch(scenario -> scenario.behaviour().keySet().containsAll(List.of("local", "grid"))
                && scenario.bounds().keySet().containsAll(List.of("local", "grid"))));
    }

    @Test
    void saysTheRowOfAProcessFaultAndActsOnItsProcess() {
        FaultScenario workerProcess = FaultScenarios.named("P1-worker-process").orElseThrow();

        assertEquals("Scenario: P1-worker-process at W4; stops the worker process of n3 at the same instant, failure kind process; they host its worker only: "
                + "n3's MongoDB secondary, Consul server and control follower keep running; within the declared tolerance: yes; runs per design: 1", workerProcess.row());
        assertEquals(List.of("worker"), workerProcess.operationArguments());
        assertEquals("deployment.process-kill", workerProcess.kind().fault());
    }

    @Test
    void givesTheFirstWordOfALimitTestsToleranceAsBenchFaultTakesIt() {
        FaultScenario twoNodes = FaultScenarios.named("F2-two-nodes").orElseThrow();

        assertEquals("no", twoNodes.toleranceWord());
        assertEquals(List.of(), twoNodes.operationArguments());
        assertEquals("deployment.node-resume", FaultScenarios.named("F1p-one-node-paused").orElseThrow().kind().restore());
    }
}
