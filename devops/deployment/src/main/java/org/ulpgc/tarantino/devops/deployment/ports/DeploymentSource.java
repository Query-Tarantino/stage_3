package org.ulpgc.tarantino.devops.deployment.ports;

import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentInputs;
import org.ulpgc.tarantino.devops.deployment.model.deploy.NodeAddress;

import java.util.List;

/** The files of {@code cluster/} and the commit of the images a deployment is derived from (SPEC §2.4). */
public interface DeploymentSource {

    DeploymentInputs inputs(String design, String configuration, List<NodeAddress> nodes);

    String corpusImage();
}
