package org.ulpgc.tarantino.devops.integrationtest.ports;

import org.ulpgc.tarantino.devops.integrationtest.model.recovery.ContainerState;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The development stack of {@code docker-compose.dev.yml} with {@code scripts/recovery/recovery.env}, as the recovery
 * rows drive it (SPEC §8.2). Every method throws when its {@code docker} command fails.
 */
public interface DevStack {

    /** From now on the stack seeds its books from the mirror ({@code TARANTINO_CANDIDATES=mirror}). */
    void seedFromMirror();

    void buildBench();

    /** Removes everything with its volumes and starts again, with these variables for this start only. */
    void freshStart(Map<String, String> variables, int workers, int controls);

    /** Starts the workers and control instances that are missing, without touching the others. */
    void startMissing(int workers, int controls);

    List<String> workers(boolean stoppedToo);

    Optional<ContainerState> state(String container);

    void docker(String verb, String container);

    void service(String verb, String service);

    /** The node, that is the container, that holds the control leadership in {@code cluster_state}. */
    String controlLeader();

    /** Runs the bench tool in its container on the stack's network: its exit code. */
    int bench(List<String> arguments);

    /** Starts a crashed worker again as it was, without its crash point, after keeping its log there. */
    void restartWithoutCrashPoint(String container, Path crashedLog);

    /** Every service's log into that directory, one file per service. */
    void saveLogs(Path directory);
}
