package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Every line an operation printed. */
final class CollectedOutput implements OperationOutput {

    final List<String> lines = new CopyOnWriteArrayList<>();

    @Override
    public void line(String text) {
        lines.add(text);
    }

    @Override
    public void run(String runId) {
    }
}
