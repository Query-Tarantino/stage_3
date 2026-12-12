package org.ulpgc.tarantino.devops.monitor.ports;

import java.util.function.Consumer;

/** The two streams of {@code monitor.node-samples} on this node, each printing until its thread is interrupted (SPEC §14.7). */
public interface SampleStreams {

    /** The lines of {@code docker stats --format '{{json .}}'}: its exit code. */
    int containers(Consumer<String> lines);

    /** {@code source host} or {@code source docker-vm}, then the lines of the host loop: its exit code. */
    int host(Consumer<String> lines);
}
