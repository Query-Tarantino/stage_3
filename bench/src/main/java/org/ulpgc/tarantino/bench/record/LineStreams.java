package org.ulpgc.tarantino.bench.record;

import java.io.BufferedReader;
import java.util.List;

/** Starts a command and gives the lines of its output as they come, until it ends or the recording stops. */
@FunctionalInterface
interface LineStreams {

    BufferedReader open(List<String> command);
}
