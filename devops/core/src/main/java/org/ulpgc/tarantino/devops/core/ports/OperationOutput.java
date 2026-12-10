package org.ulpgc.tarantino.devops.core.ports;

/** Where an operation writes what it does: its log lines and the runs it opens (SPEC §14.2). */
public interface OperationOutput {

    void line(String text);

    void run(String runId);
}
