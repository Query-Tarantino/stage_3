package org.ulpgc.tarantino.devops.integrationtest.model.fault;

import java.util.Locale;

/**
 * How a scenario stops its nodes (SPEC §8.3), with the node operations of SPEC §14.7 that fail and restore them, as
 * {@code scripts/chaos/lib.sh} chose its scripts.
 */
public enum FailureKind {

    STOP("deployment.node-stop", "deployment.node-restore"),
    PAUSE("deployment.node-pause", "deployment.node-resume"),
    PROCESS("deployment.process-kill", "deployment.process-start");

    private final String fault;
    private final String restore;

    FailureKind(String fault, String restore) {
        this.fault = fault;
        this.restore = restore;
    }

    public String fault() {
        return fault;
    }

    public String restore() {
        return restore;
    }

    /** As {@code bench fault} and {@code fault.json} write it. */
    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }
}
