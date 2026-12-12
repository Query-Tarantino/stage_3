package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Runs opened as {@value #RUN_ID} under the runs directory, written down as steps. */
final class ScriptedRuns implements RunRecords {

    static final String RUN_ID = "run-1";

    private final List<String> steps;

    ScriptedRuns(List<String> steps) {
        this.steps = steps;
    }

    @Override
    public String open(Path runs, String experiment, List<String> command, Map<String, String> environment) {
        steps.add("open " + experiment);
        try {
            Files.createDirectories(runs.resolve(RUN_ID));
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
        return RUN_ID;
    }

    @Override
    public void close(Path runDirectory, Map<String, String> environment) {
        steps.add("close");
    }
}
