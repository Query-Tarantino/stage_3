package org.ulpgc.tarantino.devops.integrationtest.ports;

/** The resources of every node being recorded into a run, as {@code bench record} recorded them until it was stopped (SPEC §9). */
public interface Recording {

    /** Stops every stream and waits until each has written its last row: the number of streams that failed. */
    int stop() throws InterruptedException;
}
