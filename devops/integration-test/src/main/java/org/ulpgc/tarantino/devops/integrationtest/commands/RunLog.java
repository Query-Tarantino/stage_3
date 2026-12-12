package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** An operation's output, every line also kept to be written into its run as {@code log.txt}, as the scripts' {@code tee} did. */
public final class RunLog implements OperationOutput {

    private final OperationOutput output;
    private final List<String> lines = new ArrayList<>();

    public RunLog(OperationOutput output) {
        this.output = output;
    }

    @Override
    public synchronized void line(String text) {
        lines.add(text);
        output.line(text);
    }

    @Override
    public void run(String runId) {
        output.run(runId);
    }

    public synchronized List<String> lines() {
        return List.copyOf(lines);
    }

    public synchronized void keepIn(Path file) {
        try {
            Files.write(file, lines);
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }
}
