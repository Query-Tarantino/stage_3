package org.ulpgc.tarantino.devops.core.ports;

import org.ulpgc.tarantino.devops.core.model.OperationName;

import java.util.List;

/** One operation of the desktop service, the same from the CLI and from the admin API (SPEC §14.2). */
public interface Operation {

    OperationName name();

    String usage();

    /** Whether it changes its group's deployment, and so needs the group's lock (SPEC §14.2). */
    default boolean changesDeployment() {
        return false;
    }

    /** Runs it and gives its exit code: 0 when it succeeded. */
    int run(List<String> arguments, OperationOutput output) throws Exception;
}
