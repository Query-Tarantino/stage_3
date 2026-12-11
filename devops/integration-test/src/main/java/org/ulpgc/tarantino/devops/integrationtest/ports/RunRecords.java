package org.ulpgc.tarantino.devops.integrationtest.ports;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** {@code bench manifest start} and {@code finish} (SPEC §9). */
public interface RunRecords {

    /** Opens a run in that directory of runs, recording the TARANTINO_ variables of that environment: its id. */
    String open(Path runs, String experiment, List<String> command, Map<String, String> environment);

    /** Closes the run with the same environment it was opened with. */
    void close(Path runDirectory, Map<String, String> environment);
}
