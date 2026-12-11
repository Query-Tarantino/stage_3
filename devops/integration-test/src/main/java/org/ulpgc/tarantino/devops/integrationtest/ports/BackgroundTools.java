package org.ulpgc.tarantino.devops.integrationtest.ports;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.util.List;
import java.util.Map;

/**
 * The {@code bench} tools that run beside an experiment until it stops them, {@code fault-load}, {@code health} and {@code stats},
 * in this JVM with their arguments and environment, printing into that output (SPEC §8.4, §14.2).
 */
public interface BackgroundTools {

    String FAULT_LOAD = "fault-load";
    String HEALTH = "health";
    String STATS = "stats";

    /** Starts that tool; it runs until {@link Running#stop()}. */
    Running start(String tool, List<String> arguments, Map<String, String> environment, OperationOutput output);

    /** A tool that was started. */
    interface Running {

        /** Stops it cleanly and gives its exit code, or the one it ended with by itself. */
        int stop() throws InterruptedException;
    }
}
