package org.ulpgc.tarantino.devops.integrationtest.ports;

import java.time.Duration;

/** A node operation started on one node seat, which runs until it ends or the operator machine stops it (SPEC §14.7). */
public interface NodeJob {

    /** Whether it ended within that time. */
    boolean awaitEnd(Duration timeout) throws InterruptedException;

    void stop();
}
