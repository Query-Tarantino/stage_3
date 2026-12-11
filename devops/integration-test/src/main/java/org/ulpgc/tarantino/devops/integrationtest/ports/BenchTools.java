package org.ulpgc.tarantino.devops.integrationtest.ports;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.util.List;
import java.util.Map;

/**
 * The tools of {@code bench} and {@code checks}, run in this JVM with their arguments and environment, printing into that
 * output and giving their exit code (SPEC §14.2).
 */
public interface BenchTools {

    int bench(List<String> arguments, Map<String, String> environment, OperationOutput output);

    int checks(List<String> arguments, Map<String, String> environment, OperationOutput output);
}
