package org.ulpgc.tarantino.devops.integrationtest.model.campaign;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CampaignPlanTest {

    @Test
    void plansTheFourBlocksAsAllShDidWithOperationsInsteadOfScripts() {
        List<String> steps = texts("--course-client", "load-test.jar");

        assertEquals(List.of("integration-test.design-comparison --repetition 1", "integration-test.grid-backups --repetition 1",
                "integration-test.design-comparison --repetition 2"), steps.subList(0, 3));
        assertEquals("integration-test.course-client local load-test.jar", steps.get(9));
        assertEquals(List.of("integration-test.fault F1-one-node local --run 1", "integration-test.fault F1-one-node grid --run 1"), steps.subList(14, 16));
        assertEquals(List.of("fault-summary local this-commit", "fault-summary grid this-commit", "skipped six: the group has 5 nodes, not 6"),
                steps.subList(steps.size() - 3, steps.size()));
        assertEquals(6 + 8 + 10 + 3, steps.size());
    }

    @Test
    void narrowsToADesignAndToScriptsOfTheBlocksItKeeps() {
        assertEquals(List.of("integration-test.routing-trace grid"), texts("--only", "behaviour", "--design", "grid", "--script", "routing-trace"));
        assertEquals(List.of("integration-test.fault F3-three-nodes local --run 1", "integration-test.fault F3-three-nodes local --run 2",
                "fault-summary local every-commit"), texts("--only", "six", "--design", "local"));
    }

    @Test
    void refusesTheFiltersAllShRefused() {
        CampaignSelection selection = CampaignSelection.parse(List.of("--design", "grid", "--script", "role-rotaton")).orElseThrow();

        List<String> refusals = CampaignPlan.filterRefusals(selection, CampaignPlan.steps(selection, 3, 5));

        assertEquals(List.of("--design narrows blocks behaviour, faults and six: each script of block comparison runs both designs",
                "--script cannot narrow blocks faults and six, whose bench fault-summary reads every run of the block",
                "--script role-rotaton names no step of the selected blocks"), refusals);
        CampaignSelection nothing = CampaignSelection.parse(List.of("--only", "behaviour", "--script", "design-comparison")).orElseThrow();
        assertEquals(List.of("--script design-comparison names no step of the selected blocks", "the filters leave no step to run"),
                CampaignPlan.filterRefusals(nothing, CampaignPlan.steps(nothing, 3, 5)));
    }

    @Test
    void readsOnlyTheFlagsAndValuesAllShTook() {
        assertTrue(CampaignSelection.parse(List.of("--only", "everything")).isEmpty());
        assertTrue(CampaignSelection.parse(List.of("--design")).isEmpty());
        assertTrue(CampaignSelection.parse(List.of("--script", "a b")).isEmpty());
        assertTrue(CampaignSelection.parse(List.of("--fast")).isEmpty());
        assertTrue(CampaignSelection.parse(List.of("--dry-run", "--only", "faults")).orElseThrow().dryRun());
    }

    private static List<String> texts(String... flags) {
        return CampaignPlan.steps(CampaignSelection.parse(List.of(flags)).orElseThrow(), 3, 5).stream().map(CampaignStep::text).toList();
    }
}
