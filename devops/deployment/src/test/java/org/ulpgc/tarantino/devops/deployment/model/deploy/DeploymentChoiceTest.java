package org.ulpgc.tarantino.devops.deployment.model.deploy;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeploymentChoiceTest {

    @Test
    void readsTheVariantsAfterTheDesignAndTheConfigurationAndGivesThemBackInNameOrder() {
        DeploymentChoice choice = DeploymentChoice.given(List.of("grid", "W2", "TARANTINO_INDEX_BATCH=500", "TARANTINO_CANDIDATES=tranche1_ids.txt")).orElseThrow();

        assertEquals(Map.of("TARANTINO_INDEX_BATCH", "500", "TARANTINO_CANDIDATES", "tranche1_ids.txt"), choice.variants());
        assertEquals(List.of("grid", "W2", "TARANTINO_CANDIDATES=tranche1_ids.txt", "TARANTINO_INDEX_BATCH=500"), choice.arguments());
    }

    @Test
    void refusesVariantsThatWouldPreventTheServicesFromStarting() {
        for (String invalid : List.of("TARANTINO_INDEX_BATCH=0", "TARANTINO_DOCUMENT_REPLICAS=-1",
                "TARANTINO_GRID_BACKUPS=7", "TARANTINO_ROUTING=unknown", "TARANTINO_GATEWAY_RETRY=maybe",
                "TARANTINO_CANDIDATES=../missing.txt")) {
            assertEquals(Optional.empty(), DeploymentChoice.given(List.of("grid", "W2", invalid)), invalid);
        }
    }

    @Test
    void refusesAVariableThatIsNotAVariantAndAVariantGivenTwice() {
        assertEquals(Optional.empty(), DeploymentChoice.given(List.of("local", "W4", "TARANTINO_LEASE_SECONDS=6")));
        assertEquals(Optional.empty(), DeploymentChoice.given(List.of("local", "W4", "TARANTINO_INDEX_BATCH=5", "TARANTINO_INDEX_BATCH=6")));
        assertEquals(Optional.empty(), DeploymentChoice.given(List.of("local")));
    }
}
