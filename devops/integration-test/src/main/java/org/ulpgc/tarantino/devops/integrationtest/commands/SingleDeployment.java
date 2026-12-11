package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Runs a {@link GroupExperiment} as its script did: a fresh deployment, then one run with its plan, its steps, the
 * collected logs, what needs them, its manifest closed whatever failed in between, and what needs it closed.
 */
public final class SingleDeployment {

    private static final String RUNS = "benchmarks/runs";

    private final GroupDeployment group;
    private final RunRecords records;
    private final Path root;

    public SingleDeployment(GroupDeployment group, RunRecords records, Path root) {
        this.group = group;
        this.records = records;
        this.root = root;
    }

    public int run(GroupExperiment experiment, String design, List<String> command, OperationOutput output) throws InterruptedException {
        DeploymentChoice choice = experiment.choice(design);
        if (group.teardown(output) != 0 || group.deploy(choice, output) != 0) {
            output.line(experiment.name() + ": the deployment failed, so nothing was measured");
            return 1;
        }
        Map<String, String> environment = group.environment(choice);
        String runId = records.open(root.resolve(RUNS), experiment.name() + "-" + design, command, environment);
        RunLog log = new RunLog(output);
        log.run(runId);
        ExperimentRun run = new ExperimentRun(design, root.resolve(RUNS).resolve(runId), environment, log);
        experiment.plan(design).forEach(log::line);
        try {
            boolean measured;
            try {
                measured = measureAndCollect(experiment, run);
            } finally {
                records.close(run.directory(), environment);
            }
            return experiment.afterClose(run) && measured ? 0 : 1;
        } finally {
            log.keepIn(run.directory().resolve("log.txt"));
        }
    }

    private boolean measureAndCollect(GroupExperiment experiment, ExperimentRun run) throws InterruptedException {
        boolean measured = false;
        boolean collected;
        try {
            measured = experiment.measure(run);
        } finally {
            collected = group.collect(run.directory(), Optional.empty(), run.log()) == 0;
            if (!collected) {
                run.fail(experiment.name(), "collect did not copy every log");
            }
        }
        return experiment.afterCollect(run) && measured && collected;
    }
}
