package org.ulpgc.tarantino.devops.deployment.adapters;

import org.ulpgc.tarantino.common.distribution.DistributionManifest;
import org.ulpgc.tarantino.devops.core.adapters.Distribution;
import org.ulpgc.tarantino.devops.core.adapters.EnvFiles;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentInputs;
import org.ulpgc.tarantino.devops.deployment.model.deploy.NodeAddress;
import org.ulpgc.tarantino.devops.deployment.ports.DeploymentSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** {@code cluster/configurations/}, {@code cluster/designs/}, {@code resources.env} and {@code timing.env} of the distribution (SPEC §2.4). */
public final class ClusterFilesSource implements DeploymentSource {

    private static final String CORPUS_IMAGE = "querytarantino/tarantino-corpus:";
    private static final int CORPUS_TAG_LENGTH = 12;

    private final Distribution distribution;

    public ClusterFilesSource(Distribution distribution) {
        this.distribution = distribution;
    }

    @Override
    public DeploymentInputs inputs(DeploymentChoice choice, List<NodeAddress> nodes) {
        String candidates = choice.variants().get(DeploymentChoice.CANDIDATES);
        if (candidates != null && !DeploymentChoice.BUILT_IN_CANDIDATES.contains(candidates)
                && !Files.isRegularFile(distribution.root().resolve("workload").resolve(candidates))) {
            throw new IllegalArgumentException("Unknown candidate file: " + candidates);
        }
        Path cluster = distribution.cluster();
        return new DeploymentInputs(choice.design(), choice.configuration(),
                existing(cluster.resolve("configurations").resolve(choice.configuration() + ".env")),
                List.of(existing(cluster.resolve("resources.env")), existing(cluster.resolve("timing.env")),
                        existing(cluster.resolve("designs").resolve(choice.design() + ".env"))),
                choice.variants(), distribution.commit(), nodes);
    }

    @Override
    public String corpusImage() {
        return CORPUS_IMAGE + DistributionManifest.sha256(distribution.root().resolve("workload").resolve("corpus.sha256")).substring(0, CORPUS_TAG_LENGTH);
    }

    private static Map<String, String> existing(Path file) {
        if (!Files.isRegularFile(file)) {
            throw new IllegalStateException("The distribution lacks " + file);
        }
        return EnvFiles.read(file);
    }
}
