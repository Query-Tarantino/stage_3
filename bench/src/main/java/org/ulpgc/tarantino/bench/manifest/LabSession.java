package org.ulpgc.tarantino.bench.manifest;

import org.ulpgc.tarantino.bench.run.EnvFile;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * The session a lab run belongs to (SPEC §2.4 and §9): its {@code session_id} and the {@code run_id} of its
 * {@code lab-network} run, from {@code ~/tarantino/session.env}, and its {@code cluster/inventory.env}.
 */
public record LabSession(String sessionId, String labNetworkRunId, Map<String, String> inventory) {

    static final String SESSION_ID = "SESSION_ID";
    static final String LAB_NETWORK_RUN_ID = "LAB_NETWORK_RUN_ID";

    public static LabSession read(Path sessionEnv, Path inventory) {
        Map<String, String> session = EnvFile.read(sessionEnv);
        return new LabSession(required(session, SESSION_ID, sessionEnv), required(session, LAB_NETWORK_RUN_ID, sessionEnv),
                EnvFile.read(inventory));
    }

    private static String required(Map<String, String> variables, String name, Path file) {
        return Optional.ofNullable(variables.get(name))
                .filter(value -> !value.isBlank())
                .orElseThrow(() -> new IllegalStateException(file + " has no " + name + ": start the session with session.sh"));
    }
}
