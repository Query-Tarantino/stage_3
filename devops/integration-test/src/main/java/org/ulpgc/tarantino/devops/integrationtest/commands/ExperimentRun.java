package org.ulpgc.tarantino.devops.integrationtest.commands;

import java.nio.file.Path;
import java.util.Map;

/** One run of a {@link GroupExperiment}: its design, its directory, the environment of its deployment and its log. */
public record ExperimentRun(String design, Path directory, Map<String, String> environment, RunLog log) {

    public ExperimentRun {
        environment = Map.copyOf(environment);
    }

    /** Says a failure as the experiment's script said it, after its name. */
    public void fail(String experiment, String failure) {
        log.line(experiment + ": " + failure);
    }
}
