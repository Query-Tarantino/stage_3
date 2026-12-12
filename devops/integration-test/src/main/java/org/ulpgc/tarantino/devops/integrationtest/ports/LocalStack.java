package org.ulpgc.tarantino.devops.integrationtest.ports;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.nio.file.Path;
import java.util.List;

/**
 * The development stack on this computer as {@code local-comparison} runs it (SPEC §9): built from the checkout's
 * source, with {@code bench} and {@code checks} inside it, where every instance is reachable.
 */
public interface LocalStack {

    /** Whether the checkout has the stack's source: a clone, not a package. */
    boolean fromSource();

    /** The containers of other projects on this computer, which {@code bench stats} would count. */
    List<String> otherContainers();

    int build(OperationOutput output);

    /** Removes the stack and its volumes, then starts it in that design with that many worker processes, seeded from the mirror. */
    int freshStart(String design, int workerProcesses, OperationOutput output);

    int bench(List<String> arguments, OperationOutput output);

    int checks(List<String> arguments, OperationOutput output);

    void logs(String service, Path file);

    void remove();
}
