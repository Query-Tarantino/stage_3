package org.ulpgc.tarantino.devops.deployment.model.deploy;

import java.util.List;
import java.util.Map;

/**
 * What a deployment is derived from (SPEC §2.4): its design and configuration, the variables of
 * {@code cluster/resources.env}, {@code cluster/timing.env} and {@code cluster/designs/<design>.env}, the variants set
 * for this run (§4.7), the commit of the images and the nodes in order.
 */
public record DeploymentInputs(String design, String configuration, Map<String, String> configurationValues,
                               List<Map<String, String>> sharedFiles, Map<String, String> variants, String imageTag,
                               List<NodeAddress> nodes) {

    public DeploymentInputs {
        configurationValues = Map.copyOf(configurationValues);
        sharedFiles = List.copyOf(sharedFiles);
        variants = Map.copyOf(variants);
        nodes = List.copyOf(nodes);
    }
}
