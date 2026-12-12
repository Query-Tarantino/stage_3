package org.ulpgc.tarantino.devops.deployment.adapters;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.adapters.Distribution;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentInputs;
import org.ulpgc.tarantino.devops.deployment.model.deploy.NodeAddress;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClusterFilesSourceTest {

    private static final String COMMIT = "0123456789abcdef0123456789abcdef01234567";
    private static final List<NodeAddress> NODES = List.of(new NodeAddress("n1", "10.0.0.1"), new NodeAddress("n2", "10.0.0.2"));

    @TempDir
    Path root;

    private ClusterFilesSource source;

    @BeforeEach
    void writeTheDistribution() throws IOException {
        write("cluster/configurations/W2.env", "TARANTINO_WORKER_NODES=2\n");
        write("cluster/resources.env", "TARANTINO_WORKER_HEAP=3g\n");
        write("cluster/timing.env", "TARANTINO_LEASE_SECONDS=15\n");
        write("cluster/designs/grid.env", "TARANTINO_INDEX_DESIGN=grid\n");
        write("workload/tranche1_ids.txt", "1342\n");
        source = new ClusterFilesSource(new Distribution(root, (command, directory, environment, timeout, lines) -> {
            lines.accept(COMMIT);
            return 0;
        }));
    }

    @Test
    void readsTheConfigurationTheSharedFilesInOrderAndTheVariantsOfTheChoice() {
        DeploymentChoice choice = new DeploymentChoice("grid", "W2", Map.of(DeploymentChoice.CANDIDATES, "tranche1_ids.txt"));

        DeploymentInputs inputs = source.inputs(choice, NODES);

        assertEquals(Map.of("TARANTINO_WORKER_NODES", "2"), inputs.configurationValues());
        assertEquals(List.of(Map.of("TARANTINO_WORKER_HEAP", "3g"), Map.of("TARANTINO_LEASE_SECONDS", "15"),
                Map.of("TARANTINO_INDEX_DESIGN", "grid")), inputs.sharedFiles());
        assertEquals(choice.variants(), inputs.variants());
        assertEquals(COMMIT, inputs.imageTag());
        assertEquals(NODES, inputs.nodes());
    }

    @Test
    void takesTheBuiltInCandidatesWithoutAFileButRefusesACandidateFileItLacks() {
        DeploymentChoice mirror = new DeploymentChoice("grid", "W2", Map.of(DeploymentChoice.CANDIDATES, "mirror"));
        DeploymentChoice missing = new DeploymentChoice("grid", "W2", Map.of(DeploymentChoice.CANDIDATES, "tranche9_ids.txt"));

        assertEquals("mirror", source.inputs(mirror, NODES).variants().get(DeploymentChoice.CANDIDATES));
        assertThrows(IllegalArgumentException.class, () -> source.inputs(missing, NODES));
    }

    @Test
    void refusesAConfigurationTheDistributionLacks() {
        assertThrows(IllegalStateException.class, () -> source.inputs(new DeploymentChoice("grid", "W9"), NODES));
    }

    private void write(String file, String content) throws IOException {
        Path path = root.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }
}
