package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;

import java.util.List;

/**
 * An experiment that deploys the group once and measures it in one run (SPEC §9): {@code index-freshness},
 * {@code role-rotation} and {@code course-client}.
 */
public interface GroupExperiment {

    /** The experiment's name; its run is {@code <name>-<design>}. */
    String name();

    DeploymentChoice choice(String design);

    /** What {@code --dry-run} printed, hypotheses first; the run's log starts with it too. */
    List<String> plan(String design);

    /** Its steps on the deployed group, before the logs are collected; {@code false} when one failed. */
    boolean measure(ExperimentRun run) throws InterruptedException;

    /** What needs the collected logs; {@code false} when it failed. */
    default boolean afterCollect(ExperimentRun run) throws InterruptedException {
        return true;
    }

    /** What needs the closed manifest, with the clock offsets at the run's end; {@code false} when it failed. */
    default boolean afterClose(ExperimentRun run) throws InterruptedException {
        return true;
    }
}
