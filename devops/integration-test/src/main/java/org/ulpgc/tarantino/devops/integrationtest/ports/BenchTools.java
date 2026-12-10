package org.ulpgc.tarantino.devops.integrationtest.ports;

import java.util.List;

/** The tools of {@code bench}, run in this JVM with their arguments, giving their exit code (SPEC §14.8). */
public interface BenchTools {

    int run(List<String> arguments);
}
