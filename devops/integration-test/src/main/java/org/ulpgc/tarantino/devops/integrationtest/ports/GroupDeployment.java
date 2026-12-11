package org.ulpgc.tarantino.devops.integrationtest.ports;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The group this operator machine deploys: deploying, tearing down, its lab environment, its resources and its logs (SPEC §14.7). */
public interface GroupDeployment {

    int deploy(DeploymentChoice choice, OperationOutput output) throws InterruptedException;

    int teardown(OperationOutput output) throws InterruptedException;

    /** What {@code export_lab_defaults} exported for the tools: the deployment's files and the addresses of {@code n1} to {@code n3}. */
    Map<String, String> environment(DeploymentChoice choice);

    /** The environment of the last deployment, or of the group's design at {@code W4} before any, as the scripts read {@code deployment.env}. */
    Map<String, String> environment();

    /** The LAN address of the computer in that node seat, empty when no computer has it. */
    Optional<String> nodeAddress(String seat);

    /** The public URLs of the gateways of {@code n1} and {@code n2}, which the search phases load (SPEC §9). */
    List<String> loadGateways();

    int collect(Path runDirectory, Optional<String> trial, OperationOutput output) throws InterruptedException;

    /**
     * Runs that node operation of SPEC §14.7 on those node seats at once, as the chaos scripts ran theirs in parallel,
     * and gives how many did not succeed.
     */
    int onNodes(List<String> seats, String operation, List<String> arguments, OperationOutput output) throws InterruptedException;

    /** Starts that node operation on one node seat, its log going to {@code output}, without waiting for it. */
    NodeJob startOnNode(String seat, String operation, List<String> arguments, OperationOutput output);

    /** Starts recording every node's resources into that run, as {@code bench record <run dir>} did. */
    Recording record(Path runDirectory);
}
