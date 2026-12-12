package org.ulpgc.tarantino.devops.deployment.commands;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.ulpgc.tarantino.devops.core.adapters.EnvFiles;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentInputs;
import org.ulpgc.tarantino.devops.deployment.model.deploy.NodeAddress;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlanDeploymentTest {

    private static final Path REPOSITORY = Path.of("../..");
    private static final Path CLUSTER = REPOSITORY.resolve("cluster");
    private static final Path EXPECTED = Path.of("src/test/resources/deploy");

    @ParameterizedTest
    @CsvSource({"W4,n1", "W4,n4", "W2P4,n1", "W2P4,n4"})
    void derivesTheNodeEnvironmentThatDeployShDerives(String configuration, String node) {
        DeploymentInputs inputs = new DeploymentInputs("grid", configuration,
                EnvFiles.read(CLUSTER.resolve("configurations").resolve(configuration + ".env")),
                List.of(EnvFiles.read(CLUSTER.resolve("resources.env")), EnvFiles.read(CLUSTER.resolve("timing.env")),
                        EnvFiles.read(CLUSTER.resolve("designs").resolve("grid.env"))),
                Map.of("TARANTINO_INDEX_BATCH", "200"), "0123456789abcdef0123456789abcdef01234567",
                List.of(new NodeAddress("n1", "10.0.0.11"), new NodeAddress("n2", "10.0.0.12"),
                        new NodeAddress("n3", "10.0.0.13"), new NodeAddress("n4", "10.0.0.14")));

        Map<String, String> planned = new PlanDeployment().plan(inputs).get(node);

        assertEquals(EnvFiles.read(EXPECTED.resolve(configuration + "-grid-" + node + ".env")), planned);
    }
}
